package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.domain.image.scheduler.DeleteStoredFiles;
import com.logline.domain.image.storage.S3ImageStorage;
import com.logline.domain.image.storage.StorageFailure;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** E20. 실제 S3 클라이언트를 응답하지 않거나 거절하는 가짜 서버에 붙인다. */
@Import(ImageStorageFailureTest.Storage.class)
@ExtendWith(OutputCaptureExtension.class)
class ImageStorageFailureTest extends ImageTestBase {

    /** 메서드마다의 답. 0은 5초보다 오래 답하지 않는 것이다. */
    private static final Map<String, Integer> ANSWERS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicInteger> REQUESTS = new ConcurrentHashMap<>();
    private static final HttpServer STUB = stub();

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        S3ImageStorage realStorage() {
            return new S3ImageStorage(URI.create("http://127.0.0.1:" + STUB.getAddress().getPort()),
                    "test-region", "bucket", "test", "test");
        }
    }

    @Autowired
    DataSource pool;

    @Autowired
    DeleteStoredFiles deletions;

    @AfterEach
    void healthyAgain() {
        ANSWERS.clear();
        REQUESTS.clear();
    }

    @Test
    void noResponseIsRetriedExactlyOnceThenReverted() throws Exception {
        ApiClient client = member("subject-1", "writer");
        ANSWERS.put("PUT", 0);
        long started = System.nanoTime();

        HttpResponse<String> response = client.upload(TestImages.file(files, jpeg()));

        long seconds = Duration.ofNanos(System.nanoTime() - started).toSeconds();
        System.out.println("E20 timeout: PUT=" + requests("PUT") + " seconds=" + seconds);
        assertReverted(response);
        // SDK가 스스로 다시 보내면 두 번보다 많다.
        assertThat(requests("PUT")).isEqualTo(2);
        assertThat(seconds).isBetween(10L, 15L);
    }

    @Test
    void rejectionIsNotRetriedAndAlertsAtOnce(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "writer");
        for (int status : new int[] {403, 500, 503}) {
            ANSWERS.put("PUT", status);
            REQUESTS.clear();

            assertReverted(client.upload(TestImages.file(files, jpeg())));

            assertThat(requests("PUT")).as("status " + status).isEqualTo(1);
        }
        assertThat(output.getOut()).contains("storage_write_rejected");
    }

    @Test
    void repeatedSilenceAlertsOnTheTenthFailure(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "writer");
        storage.beforeWrite = name -> {
            throw new StorageFailure(true, null);
        };
        Path content = TestImages.file(files, jpeg());
        for (int i = 0; i < 9; i++) {
            assertReverted(client.upload(content));
        }
        assertThat(output.getOut()).doesNotContain("storage_unresponsive");
        assertReverted(client.upload(content));
        assertThat(output.getOut()).containsOnlyOnce("storage_unresponsive");
    }

    @Test
    void aMissingFileIs404AndAlertsOncePerHourAndASilentReadIs503(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "writer");
        String src = uploaded(client, jpeg()).get("src").asString();

        assertThat(client.get(src).statusCode()).isEqualTo(404);
        assertThat(client.get(src).statusCode()).isEqualTo(404);
        assertThat(output.getOut()).containsOnlyOnce("image_file_missing");

        ANSWERS.put("GET", 0);
        REQUESTS.clear();
        HttpResponse<String> silent = client.get(src);
        assertThat(silent.statusCode()).as(silent.body()).isEqualTo(503);
        assertThat(requests("GET")).isEqualTo(1);
    }

    /** 저장소가 5초 멈춰도 DB 연결을 붙잡지 않는다(풀은 10개, 올리기는 12개). */
    @Test
    void aStalledStorageDoesNotDrainTheConnectionPool() throws Exception {
        ApiClient client = member("subject-1", "writer");
        storage.beforeWrite = name -> {
            if (name.endsWith("/main")) {
                sleep(5_000);
            }
        };
        Path content = TestImages.file(files, jpeg());
        String token = client.token();
        HikariDataSource hikari = pool.unwrap(HikariDataSource.class);

        try (var threads = Executors.newFixedThreadPool(12)) {
            List<Future<Integer>> uploads = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                uploads.add(threads.submit(() -> client.upload(content, token).statusCode()));
            }
            sleep(2_000);
            long waiting = count("images WHERE state = 'PENDING'");
            int active = hikari.getHikariPoolMXBean().getActiveConnections();
            long started = System.nanoTime();
            HttpResponse<String> settings = client.get("/api/blog");
            long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();

            System.out.println("pool: pending=" + waiting + " active=" + active + " blog=" + millis + "ms");
            assertThat(waiting).isEqualTo(12);
            assertThat(active).isZero();
            assertThat(settings.statusCode()).isEqualTo(200);
            assertThat(millis).isLessThan(500);
            for (Future<Integer> upload : uploads) {
                assertThat(upload.get()).isEqualTo(201);
            }
        }
    }

    private void assertReverted(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(503);
        assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo("STORAGE_UNAVAILABLE");
        assertThat(count("images")).isZero();
        assertThat(usedBytes("writer")).isZero();
        // 쓰다 만 파일은 10분 뒤에 지운다.
        assertThat(db.sql("SELECT bool_and(next_attempt_at > now() + interval '9 minutes') FROM object_deletions")
                .query(Boolean.class).single()).isTrue();
    }

    private static int requests(String method) {
        AtomicInteger count = REQUESTS.get(method);
        return count == null ? 0 : count.get();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpServer stub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/", exchange -> {
                String method = exchange.getRequestMethod();
                exchange.getRequestBody().readAllBytes();
                boolean list = String.valueOf(exchange.getRequestURI().getQuery()).contains("list-type");
                Integer answer = list ? null : ANSWERS.get(method);
                if (!list) {
                    REQUESTS.computeIfAbsent(method, m -> new AtomicInteger()).incrementAndGet();
                }
                if (answer != null && answer == 0) {
                    sleep(8_000);
                    exchange.close();
                    return;
                }
                int status = answer != null ? answer
                        : method.equals("DELETE") ? 204 : method.equals("GET") && !list ? 404 : 200;
                String xml = list
                        ? "<ListBucketResult><IsTruncated>false</IsTruncated></ListBucketResult>"
                        : status >= 300 ? "<Error><Code>" + (status == 404 ? "NoSuchKey" : "Failed")
                                + "</Code></Error>" : "";
                byte[] body = xml.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
                if (body.length > 0) {
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                }
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
