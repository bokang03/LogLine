package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.dev.LocalImageStorage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * C9. 힙 1GB에서 5,000만 픽셀 10장을 동시에 올린다. 메모리를 많이 써서 largeImageTest 작업에서 따로 돌린다.
 */
@Tag("large")
@Import(LargeImageMemoryTest.Storage.class)
@ExtendWith(OutputCaptureExtension.class)
class LargeImageMemoryTest extends ImageTestBase {

    private static final int WIDTH = 8660;
    private static final int HEIGHT = 5773;

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        LocalImageStorage realStorage() throws IOException {
            Path directory = Files.createTempDirectory("logline-large-test-");
            directory.toFile().deleteOnExit();
            return new LocalImageStorage(directory);
        }
    }

    @Test
    void tenHugeJpegsAtOnceNeverRunOutOfMemory(CapturedOutput output) throws Exception {
        upload("jpeg", output);
    }

    @Test
    void tenHugePngsAtOnceNeverRunOutOfMemory(CapturedOutput output) throws Exception {
        upload("png", output);
    }

    /** 4,900만 픽셀 10스캔은 받고, 5억을 넘는 것은 차례를 기다리기 전에 거절한다. */
    @Test
    void progressiveJpegIsAcceptedUpToTheScanLimit() throws Exception {
        ApiClient client = member("subject-1", "writer");
        byte[] accepted = TestImages.progressive(TestImages.picture(7000, 7000));
        assertThat(TestImages.scans(accepted)).isEqualTo(10);
        long started = System.nanoTime();
        uploaded(client, accepted);
        long acceptedMillis = (System.nanoTime() - started) / 1_000_000;

        Path rejected = TestImages.file(files, TestImages.progressive(TestImages.picture(7100, 7100)));
        started = System.nanoTime();
        HttpResponse<String> response = client.upload(rejected);
        System.out.println("scans 7000x7000=" + acceptedMillis + "ms 7100x7100 rejected in "
                + (System.nanoTime() - started) / 1_000_000 + "ms");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(422);
        assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo("IMAGE_TOO_LARGE");
    }

    /** 한 회원이 오래 걸리는 파일을 여러 장 올려도 다른 회원은 남은 한 자리를 쓴다. */
    @Test
    void oneMemberCannotTakeBothTurns() throws Exception {
        ApiClient busy = member("subject-1", "writer");
        ApiClient other = member("subject-2", "other");
        Path slow = TestImages.file(files, TestImages.progressive(TestImages.picture(7000, 7000)));
        String token = busy.token();
        try (var threads = Executors.newFixedThreadPool(8)) {
            List<Future<Integer>> uploads = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                uploads.add(threads.submit(() -> busy.upload(slow, token).statusCode()));
            }
            Thread.sleep(500);
            long started = System.nanoTime();
            HttpResponse<String> response = other.upload(TestImages.file(files, jpeg()));
            long millis = (System.nanoTime() - started) / 1_000_000;
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> upload : uploads) {
                statuses.add(upload.get());
            }
            System.out.println("turns other=" + response.statusCode() + " " + millis + "ms busy=" + statuses);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
            assertThat(millis).isLessThan(3_000);
            assertThat(statuses).allMatch(status -> status == 201 || status == 503);
        }
    }

    private void upload(String format, CapturedOutput output) throws Exception {
        assertThat(Runtime.getRuntime().maxMemory()).as("힙 1GB에서 시험한다").isLessThanOrEqualTo(1L << 30);
        assertThat((long) WIDTH * HEIGHT).isBetween(49_900_000L, 50_000_000L);
        ApiClient client = member("subject-1", "writer");
        Path content = huge(format);
        String token = client.token();
        List<MemoryPoolMXBean> heap = ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(pool -> pool.getType() == MemoryType.HEAP).toList();
        heap.forEach(MemoryPoolMXBean::resetPeakUsage);

        List<Integer> statuses = new ArrayList<>();
        long started = System.nanoTime();
        try (var threads = Executors.newFixedThreadPool(10)) {
            List<Future<Integer>> uploads = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                uploads.add(threads.submit(() -> client.upload(content, token).statusCode()));
            }
            for (Future<Integer> upload : uploads) {
                statuses.add(upload.get());
            }
        }

        long peak = heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        System.out.println("C9 " + format + " statuses=" + statuses
                + " seconds=" + (System.nanoTime() - started) / 1_000_000_000
                + " fileKB=" + Files.size(content) / 1024 + " peakHeapMB(sum of pools)=" + peak / 1024 / 1024);
        assertThat(statuses).allMatch(status -> status == 201 || status == 503);
        assertThat(statuses).contains(201);
        assertThat(output.getOut()).doesNotContain("image_out_of_memory", "OutOfMemoryError");
        assertThat(count("images WHERE state = 'PENDING'")).isZero();
    }

    private Path huge(String format) throws IOException {
        Path file = files.resolve("huge." + format);
        BufferedImage picture = TestImages.picture(WIDTH, HEIGHT);
        ImageIO.write(picture, format, file.toFile());
        return file;
    }
}
