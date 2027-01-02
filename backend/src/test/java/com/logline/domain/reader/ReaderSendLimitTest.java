package com.logline.domain.reader;

import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import com.logline.ApiClient;
import com.logline.domain.image.TestImages;
import com.logline.domain.image.storage.TempSpace;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 설계 5.4: 한 IP는 50건까지, 한 건은 정한 시간 안에 끝나야 한다. 시험에서는 시간을 짧게 둔다. */
@TestPropertySource(properties = "logline.reader.send-time-limit=8s")
class ReaderSendLimitTest extends ReaderTestBase {

    @MockitoBean
    TempSpace temp;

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

    private String publicImage() throws Exception {
        // 람다라서 감싸지 못하고 바꿔 끼운다. 평소에는 공간이 넉넉하다.
        doReturn(Long.MAX_VALUE).when(temp).usableBytes();
        ApiClient owner = member("s1", "writer");
        String key = uploaded(owner, largeImage()).get("imageKey").asString();
        var content = content("글", "<p>a</p>" + img(key));
        publish(owner, create(owner, content), 1, "PUBLIC", content);
        return key;
    }

    @ExtendWith(OutputCaptureExtension.class)
    @Test
    void oneAddressHoldsAtMostFiftyAndATricklingReaderIsCutOff(CapturedOutput output) throws Exception {
        String key = publicImage();
        int size = visit("/i/" + key).body().length;
        long before = temporaryFiles();

        List<Socket> readers = new ArrayList<>();
        int[] received = new int[50];
        try {
            long started = System.nanoTime();
            for (int i = 0; i < 50; i++) {
                Socket socket = new Socket();
                socket.setReceiveBufferSize(1024);
                socket.connect(new InetSocketAddress("127.0.0.1", serverPort));
                socket.setSoTimeout(10_000);
                socket.getOutputStream().write(("GET /i/" + key + " HTTP/1.1\r\nHost: " + BLOG_HOST + "\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                readers.add(socket);
            }
            // 1초에 몇 바이트씩 읽는다.
            trickle(readers, received);
            assertThat(temporaryFiles() - before).as("보내는 중").isEqualTo(50);
            var over = visit("/i/" + key);
            assertThat(over.statusCode()).as("같은 IP의 51번째").isEqualTo(503);
            assertThat(over.headers().firstValue("Retry-After")).hasValue("2");
            assertThat(visitFrom("127.0.0.2", "/i/" + key).body()).as("다른 IP").hasSize(size);

            while (temporaryFiles() > before) {
                assertThat(Duration.ofNanos(System.nanoTime() - started)).as("시간 제한").isLessThan(Duration.ofSeconds(30));
                trickle(readers, received);
            }
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isGreaterThan(Duration.ofSeconds(7));
            assertThat(visit("/i/" + key).body()).as("자리를 돌려받았다").hasSize(size);

            // 서버가 연결을 끊었다. 남은 것을 읽으면 이미지를 다 받기 전에 끝난다.
            byte[] buffer = new byte[65536];
            for (int i = 0; i < readers.size(); i++) {
                try {
                    for (int read; (read = readers.get(i).getInputStream().read(buffer)) >= 0;) {
                        received[i] += read;
                    }
                } catch (java.net.SocketTimeoutException stillOpen) {
                    throw new AssertionError("연결이 끊기지 않았다 " + i + " received=" + received[i], stillOpen);
                } catch (IOException reset) {
                    // 끊김
                }
                assertThat(received[i]).isLessThan(size);
            }
            // 끊는 것은 정상 동작이라 오류나 알림을 남기지 않는다.
            assertThat(output.getAll()).doesNotContain("\"level\":\"ERROR\"", "unexpected_error", " ERROR ");
        } finally {
            for (Socket socket : readers) {
                socket.close();
            }
        }
    }

    private static void trickle(List<Socket> readers, int[] received) throws Exception {
        for (int i = 0; i < readers.size(); i++) {
            try {
                if (readers.get(i).getInputStream().available() > 0) {
                    received[i] += Math.max(0, readers.get(i).getInputStream().read(new byte[4]));
                }
            } catch (IOException cut) {
                // 끊긴 연결
            }
        }
        Thread.sleep(1_000);
    }

    @ExtendWith(OutputCaptureExtension.class)
    @Test
    void lowTemporarySpaceStopsUploadsFirstAndEachUseIsReportedOnceInFiveMinutes(CapturedOutput output)
            throws Exception {
        String key = publicImage();
        ApiClient uploader = member("s2", "other");
        var file = TestImages.file(files, TestImages.encode(TestImages.picture(40, 20), "jpeg"));

        doReturn(500L << 20).when(temp).usableBytes();
        assertThat(uploader.upload(file).statusCode()).as("500MB 올리기").isEqualTo(503);
        assertThat(status("/i/" + key)).as("500MB 보기").isEqualTo(200);
        assertThat(alerts(output, "upload")).isEqualTo(1);
        assertThat(alerts(output, "view")).isZero();

        doReturn(100L << 20).when(temp).usableBytes();
        for (int i = 0; i < 3; i++) {
            assertThat(uploader.upload(file).statusCode()).isEqualTo(503);
            assertThat(status("/i/" + key)).isEqualTo(503);
        }
        assertThat(alerts(output, "upload")).isEqualTo(1);
        assertThat(alerts(output, "view")).isEqualTo(1);

        advance(Duration.ofMinutes(4));
        assertThat(status("/i/" + key)).isEqualTo(503);
        assertThat(alerts(output, "view")).isEqualTo(1);
        advance(Duration.ofMinutes(1).plusSeconds(1));
        assertThat(status("/i/" + key)).isEqualTo(503);
        assertThat(uploader.upload(file).statusCode()).isEqualTo(503);
        assertThat(alerts(output, "view")).isEqualTo(2);
        assertThat(alerts(output, "upload")).isEqualTo(2);
    }

    private static long alerts(CapturedOutput output, String use) {
        return output.getAll().lines()
                .filter(line -> line.contains("temp_space_low") && line.contains(use)).count();
    }
}
