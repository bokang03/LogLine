package com.logline.domain.reader;

import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.domain.image.TestImages;
import com.zaxxer.hikari.HikariDataSource;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/** C11: 이미지를 느리게 받거나 저장소가 느려도 글이 느려지지 않는다. 글이 많은 블로그의 목록 시간도 잰다. */
@TestPropertySource(properties = "logline.reader.miss-limit=100000")
class ReaderLoadTest extends ReaderTestBase {

    private static final int SLOW = 100;
    private static final int OPENS = 200;

    @Autowired
    DataSource dataSource;

    private static byte[] largeImage() {
        BufferedImage noise = new BufferedImage(1600, 1600, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(7);
        for (int y = 0; y < 1600; y++) {
            for (int x = 0; x < 1600; x++) {
                noise.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        return TestImages.encode(noise, "jpeg");
    }

    private static long temporaryFiles() throws IOException {
        try (Stream<Path> files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(file -> file.getFileName().toString().startsWith("logline-view-")).count();
        }
    }

    private static void await(BooleanSupplier condition, String what) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as(what).isLessThan(until);
            Thread.sleep(50);
        }
    }

    /** 한 IP는 50건까지라 100건은 두 IP에서 연다. */
    private static String address(int i) {
        return i % 2 == 0 ? "127.0.0.1" : "127.0.0.2";
    }

    private int activeConnections() {
        return ((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections();
    }

    /** 글 200회를 동시 10개로 열고 95번째 백분위 시간(ms)을 돌려준다. */
    private long openPosts(String path) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            List<CompletableFuture<Long>> opens = new ArrayList<>();
            for (int i = 0; i < OPENS; i++) {
                opens.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        long start = System.nanoTime();
                        assertThat(status(path)).isEqualTo(200);
                        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }, pool));
            }
            long[] times = opens.stream().mapToLong(CompletableFuture::join).sorted().toArray();
            return times[OPENS * 95 / 100 - 1];
        }
    }

    @Test
    void slowReadersAndSlowStorageDoNotSlowPostsAndTemporaryFilesAreRemoved() throws Exception {
        ApiClient owner = member("s1", "writer");
        String key = uploaded(owner, largeImage()).get("imageKey").asString();
        var content = content("글", "<p>a</p>" + img(key));
        long id = create(owner, content);
        publish(owner, id, 1, "PUBLIC", content);
        String post = "/@writer/posts/" + id;
        long size = visit("/i/" + key).body().length;
        openPosts(post);
        await(() -> storage.openReads.get() == 0, "열린 저장소 연결");
        long before = temporaryFiles();

        List<Socket> readers = new ArrayList<>();
        long withSlowReaders;
        try {
            for (int i = 0; i < SLOW; i++) {
                Socket socket = new Socket();
                socket.setReceiveBufferSize(1024);
                socket.bind(new InetSocketAddress(address(i), 0));
                socket.connect(new InetSocketAddress("127.0.0.1", serverPort));
                socket.getOutputStream().write(("GET /i/" + key + " HTTP/1.1\r\nHost: " + BLOG_HOST + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                readers.add(socket);
            }
            await(() -> {
                try {
                    return temporaryFiles() - before == SLOW && storage.openReads.get() == 0;
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }, "100건이 임시 파일에서 보내는 중");
            assertThat(activeConnections()).as("DB 연결").isZero();
            var over = visitFrom("127.0.0.3", "/i/" + key);
            assertThat(over.statusCode()).as("101번째").isEqualTo(503);
            assertThat(over.headers().firstValue("Retry-After")).hasValue("2");
            withSlowReaders = openPosts(post);
            assertThat(temporaryFiles() - before).as("아직 받는 중").isEqualTo(SLOW);
        } finally {
            for (Socket socket : readers) {
                socket.setSoLinger(true, 0);
                socket.close();
            }
        }
        await(() -> {
            try {
                return temporaryFiles() == before;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }, "끊긴 뒤 임시 파일이 지워진다");
        assertThat(status("/i/" + key)).isEqualTo(200);

        // 저장소가 5초 늦다.
        CountDownLatch waiting = new CountDownLatch(SLOW);
        storage.beforeRead = name -> {
            waiting.countDown();
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        long withSlowStorage;
        try (ExecutorService pool = Executors.newFixedThreadPool(SLOW)) {
            List<CompletableFuture<Integer>> images = new ArrayList<>();
            for (int i = 0; i < SLOW; i++) {
                String from = address(i);
                images.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return visitFrom(from, "/i/" + key).statusCode();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }, pool));
            }
            assertThat(waiting.await(30, TimeUnit.SECONDS)).isTrue();
            assertThat(activeConnections()).as("저장소를 기다리는 동안의 DB 연결").isZero();
            withSlowStorage = openPosts(post);
            assertThat(images.stream().map(CompletableFuture::join)).containsOnly(200);
        }
        System.out.println("load imageBytes=" + size + " p95ms slowReaders=" + withSlowReaders + " slowStorage="
                + withSlowStorage);
        assertThat(withSlowReaders).isLessThan(500);
        assertThat(withSlowStorage).isLessThan(500);
    }

    @Test
    void firstAndLastListPagesOfABlogWithFiveThousandPosts() throws Exception {
        member("s1", "writer");
        db.sql("INSERT INTO posts (blog_id, client_key, state, visibility, title, body_html, sanitizer_version, mode, body_search, title_search, tags_search,"
                + " summary, published_at) SELECT b.id, gen_random_uuid(), 'PUBLISHED', 'PUBLIC', '글 ' || n,"
                + " '<p>a</p>', 1, 'RICH', 'a', '글', '', '요약', now() - n * interval '1 minute' FROM blogs b, generate_series(1, 5000) n")
                .update();
        db.sql("ANALYZE posts").update();
        String last = db.sql("SELECT ((extract(epoch FROM published_at) * 1000000)::bigint)::text || '.' || id"
                + " FROM posts ORDER BY published_at DESC, id DESC OFFSET 4979 LIMIT 1").query(String.class).single();
        String deep = "/@writer?cursor=" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(last.getBytes(StandardCharsets.US_ASCII));
        assertThat(page(deep)).contains(">글 5000<").doesNotContain("다음 글");
        openPosts("/@writer");
        long first = openPosts("/@writer");
        long lastPage = openPosts(deep);
        System.out.println("list 5000 posts p95ms first=" + first + " last=" + lastPage);
        assertThat(first).isLessThan(500);
        assertThat(lastPage).isLessThan(500);
    }
}
