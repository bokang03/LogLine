package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 추가 지시서 v1.1. 배포 파일을 임시 폴더에서 실행해 .env 처리를 확인한다. 값에는 모두 표식을 넣는다. */
class EnvFileTest {

    private static final String MARK = "SECRET-MARK";

    @TempDir
    Path directory;

    @Test
    void readsValuesThatExistOnlyInEnvFile() throws Exception {
        writeEnvFile(settings());

        String output = run(Map.of());

        // 설정 검사를 통과해 DB 접속까지 갔다(접속할 수 없는 주소라 거기서 끝난다).
        assertThat(output).doesNotContain("필수 운영 설정").contains("flyway");
        assertThat(output).doesNotContain(MARK);
    }

    @Test
    void environmentVariableWinsOverEnvFile() throws Exception {
        Map<String, String> file = settings();
        file.put("LOGLINE_CONTACT", "");
        writeEnvFile(file);

        String output = run(Map.of("KAKAO_CLIENT_ID", "", "LOGLINE_CONTACT", MARK + "-env"));

        // 빈 환경 변수가 .env의 값을 이기고, 환경 변수 값이 .env의 빈 값을 이긴다.
        assertThat(output).contains("필수 운영 설정이 없습니다: KAKAO_CLIENT_ID\"");
        assertThat(output).doesNotContain(MARK);
    }

    @Test
    void emptyValueInEnvFileStopsStartupAndNamesOnlyTheVariable() throws Exception {
        Map<String, String> file = settings();
        file.put("LOGLINE_DB_PASSWORD", "");
        writeEnvFile(file);

        String output = run(Map.of());

        assertThat(output).contains("필수 운영 설정이 없습니다: LOGLINE_DB_PASSWORD\"");
        assertThat(output).doesNotContain(MARK);
    }

    private static Map<String, String> settings() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("LOGLINE_BASE_URL", "https://" + MARK + ".test");
        values.put("LOGLINE_APP_URL", "https://app." + MARK + ".test");
        values.put("LOGLINE_CONTACT", MARK + "-contact");
        values.put("LOGLINE_SIGNING_KEY", java.util.Base64.getEncoder()
                .encodeToString((MARK + "-signing-key-32-bytes-or-more").getBytes(StandardCharsets.UTF_8)));
        values.put("LOGLINE_S3_ENDPOINT", "https://storage." + MARK + ".test");
        values.put("LOGLINE_S3_REGION", MARK + "-region");
        values.put("LOGLINE_S3_BUCKET", MARK + "-bucket");
        values.put("LOGLINE_S3_ACCESS_KEY", MARK + "-access");
        values.put("LOGLINE_S3_SECRET_KEY", MARK + "-secret");
        values.put("LOGLINE_DB_URL", "jdbc:postgresql://127.0.0.1:1/none");
        values.put("LOGLINE_DB_USERNAME", MARK + "-user");
        values.put("LOGLINE_DB_PASSWORD", MARK + "-password");
        values.put("KAKAO_CLIENT_ID", MARK + "-kakao-id");
        values.put("KAKAO_CLIENT_SECRET", MARK + "-kakao-secret");
        values.put("GOOGLE_CLIENT_ID", MARK + "-google-id");
        values.put("GOOGLE_CLIENT_SECRET", MARK + "-google-secret");
        return values;
    }

    private void writeEnvFile(Map<String, String> values) throws IOException {
        Files.write(directory.resolve(".env"),
                values.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toList());
    }

    private String run(Map<String, String> environment) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", System.getProperty("logline.test.boot-jar"), "--server.port=0");
        builder.environment().keySet().removeIf(name -> name.startsWith("LOGLINE_") || name.startsWith("SPRING_")
                || name.startsWith("KAKAO_") || name.startsWith("GOOGLE_"));
        builder.environment().putAll(environment);
        builder.directory(directory.toFile());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isEqualTo(1);
        return output;
    }
}
