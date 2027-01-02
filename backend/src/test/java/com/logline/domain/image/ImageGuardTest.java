package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.logline.ApiClient;
import com.logline.dev.LocalImageStorage;
import com.logline.domain.image.storage.TempSpace;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** E7과 올리기 앞의 확인: 위장 파일, 압축 폭탄, 크기, 횟수, 임시 공간, 로그인 전 디스크 쓰기. */
@Import(ImageGuardTest.Storage.class)
class ImageGuardTest extends ImageTestBase {

    private static final int LIMIT = 10 * 1024 * 1024;
    private static final Path MULTIPART = temporaryDirectory();

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        LocalImageStorage realStorage() {
            return new LocalImageStorage(temporaryDirectory());
        }
    }

    @DynamicPropertySource
    static void multipart(DynamicPropertyRegistry registry) {
        registry.add("spring.servlet.multipart.location", MULTIPART::toString);
    }

    @MockitoBean
    TempSpace temp;

    @BeforeEach
    void enoughSpace() {
        when(temp.usableBytes()).thenReturn(Long.MAX_VALUE);
    }

    @Test
    void rejectsDisguisedBrokenAndOversizedFiles() throws Exception {
        ApiClient client = member("subject-1", "writer");
        byte[] noise = TestImages.encode(TestImages.noise(200, 200), "jpeg");
        byte[] png = TestImages.encode(TestImages.noise(200, 200), "png");
        byte[] gif = TestImages.gif(4, 4, 5, null, null);
        byte[] webp = java.util.Base64.getDecoder().decode(TestImages.WEBP_ALPHA);

        Map<String, byte[]> unsupported = new LinkedHashMap<>();
        unsupported.put("html", "<!doctype html><script>alert(1)</script>".getBytes());
        unsupported.put("svg", "<svg xmlns=\"http://www.w3.org/2000/svg\" onload=\"alert(1)\"/>".getBytes());
        unsupported.put("empty", new byte[0]);
        unsupported.put("only a jpeg signature", new byte[] {-1, -40, -1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0});
        unsupported.put("truncated jpeg", Arrays.copyOf(noise, noise.length / 2));
        unsupported.put("truncated png", Arrays.copyOf(png, png.length / 2));
        unsupported.put("truncated gif", Arrays.copyOf(gif, gif.length - 5));
        unsupported.put("truncated webp", Arrays.copyOf(webp, webp.length - 10));
        unsupported.put("animated webp", java.util.Base64.getDecoder().decode(TestImages.WEBP_ANIMATED));
        for (var file : unsupported.entrySet()) {
            assertRejected(client, file.getKey(), file.getValue(), 422, "IMAGE_UNSUPPORTED");
        }

        Map<String, byte[]> tooLarge = new LinkedHashMap<>();
        tooLarge.put("900M pixel png", TestImages.pngHeader(30_000, 30_000));
        tooLarge.put("side over 20000", TestImages.pngHeader(20_001, 10));
        tooLarge.put("over 50M pixels", TestImages.pngHeader(10_000, 5_001));
        tooLarge.put("501 frames", TestImages.gif(4, 4, 501, null, null));
        tooLarge.put("gif side", TestImages.gif(2561, 4, 1, null, null));
        tooLarge.put("gif total pixels", TestImages.gif(2000, 2000, 76, null, null));
        byte[] progressive = TestImages.progressive(TestImages.noise(64, 64));
        assertThat(TestImages.scans(progressive)).isEqualTo(10);
        // 5,000만 픽셀 안이지만 10스캔이면 5억을 넘는다.
        tooLarge.put("10 scans x 50.4M", TestImages.claiming(progressive, 7100, 7100));
        tooLarge.put("10 scans x 50.0M", TestImages.claiming(progressive, 7072, 7071));
        for (var file : tooLarge.entrySet()) {
            assertRejected(client, file.getKey(), file.getValue(), 422, "IMAGE_TOO_LARGE");
        }

        assertRejected(client, "10MB + 1", padded(LIMIT + 1), 413, "PAYLOAD_TOO_LARGE");
        HttpResponse<String> noFile = client.write("POST", "/api/images", "{}");
        assertThat(noFile.statusCode()).as(noFile.body()).isEqualTo(422);
        assertThat(ApiClient.json(noFile).get("errorCode").asString()).isEqualTo("INVALID_INPUT");

        assertThat(usedBytes("writer")).isZero();
        assertThat(count("images")).isZero();
        assertThat(storedFiles()).isZero();
    }

    @Test
    void acceptsTheLargestFileAndDropsAppendedContent() throws Exception {
        ApiClient client = member("subject-1", "writer");

        uploaded(client, TestImages.gif(4, 4, 500, null, null));
        uploaded(client, TestImages.progressive(TestImages.noise(300, 200)));
        String whole = uploaded(client, padded(LIMIT)).get("src").asString();
        String appended = uploaded(client, TestImages.append(
                TestImages.encode(TestImages.picture(40, 20), "png"), "<script>hidden</script>"))
                .get("src").asString();

        assertThat(client.bytes(whole).body().length).isLessThan(10_000);
        assertThat(TestImages.contains(client.bytes(appended).body(), "hidden")).isFalse();
    }

    /** 로그인, 횟수, 임시 공간에서 거절한 요청의 파일은 디스크에 쓰지 않는다. */
    @Test
    void nothingIsWrittenToDiskBeforeTheChecksPass() throws Exception {
        ApiClient member = member("subject-1", "writer");
        ApiClient anonymous = client();
        anonymous.token();
        ApiClient signingUp = client();
        login(signingUp, "subject-2");
        Path content = TestImages.file(files, padded(LIMIT - 100));

        try (WatchService watch = FileSystems.getDefault().newWatchService()) {
            MULTIPART.register(watch, StandardWatchEventKinds.ENTRY_CREATE);

            assertThat(anonymous.upload(content).statusCode()).isEqualTo(401);
            assertThat(signingUp.upload(content).statusCode()).isEqualTo(401);
            assertThat(member.upload(content, "wrong-token").statusCode()).isEqualTo(403);
            // 올리기가 아닌 주소에서는 CSRF 확인이 본문의 값을 찾으려다 파일을 풀 수 있다.
            for (String path : List.of("/login/oauth2/code/kakao", "/logout", "/api/blog")) {
                assertThat(anonymous.multipart(path, content, "wrong-token").statusCode()).isGreaterThanOrEqualTo(400);
            }
            when(temp.usableBytes()).thenReturn((1L << 30) - 1);
            HttpResponse<String> full = member.upload(content);
            assertThat(full.statusCode()).isEqualTo(503);
            assertThat(ApiClient.json(full).get("errorCode").asString()).isEqualTo("STORAGE_UNAVAILABLE");
            assertThat(watch.poll(2, TimeUnit.SECONDS)).as("임시 파일이 생기면 안 된다").isNull();

            // 같은 감시가 정상 업로드의 임시 파일은 본다.
            when(temp.usableBytes()).thenReturn(Long.MAX_VALUE);
            assertThat(member.upload(content).statusCode()).isEqualTo(201);
            WatchKey seen = watch.poll(10, TimeUnit.SECONDS);
            assertThat(seen).isNotNull();
        }
        try (var left = Files.list(MULTIPART)) {
            assertThat(left.toList()).isEmpty();
        }
    }

    @Test
    void eachMemberMayUploadAHundredTimesInTenMinutes() throws Exception {
        ApiClient first = member("subject-1", "writer");
        ApiClient second = member("subject-2", "other");
        Path content = TestImages.file(files, "not an image at all".getBytes());
        String token = first.token();
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 101; i++) {
            statuses.add(first.upload(content, token).statusCode());
        }

        assertThat(statuses.subList(0, 100)).containsOnly(422);
        assertThat(statuses.get(100)).isEqualTo(429);
        HttpResponse<String> limited = first.upload(content, token);
        assertThat(limited.headers().firstValue("Retry-After").map(Long::parseLong).orElseThrow())
                .isBetween(1L, 600L);
        assertThat(second.upload(content).statusCode()).isEqualTo(422);
        advance(Duration.ofMinutes(9));
        assertThat(first.upload(content, token).statusCode()).isEqualTo(429);
        advance(Duration.ofMinutes(1));
        assertThat(first.upload(content, token).statusCode()).isEqualTo(422);
    }

    private void assertRejected(ApiClient client, String name, byte[] content, int status, String code)
            throws IOException, InterruptedException {
        HttpResponse<String> response = client.upload(TestImages.file(files, content));
        assertThat(response.statusCode()).as(name + " " + response.body()).isEqualTo(status);
        assertThat(ApiClient.json(response).get("errorCode").asString()).as(name).isEqualTo(code);
    }

    /** 뒤를 채워 정확한 크기로 만든 JPEG */
    private static byte[] padded(int length) {
        return Arrays.copyOf(jpeg(), length);
    }

    private static Path temporaryDirectory() {
        try {
            Path directory = Files.createTempDirectory("logline-guard-test-");
            directory.toFile().deleteOnExit();
            return directory;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
