package com.logline;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.dev.LocalImageStorage;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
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
