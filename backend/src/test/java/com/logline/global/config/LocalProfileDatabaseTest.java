package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** .env에 운영 DB가 있어도 local 프로필은 접속 값을 비운다. 접속 정보는 Docker Compose에서만 받는다. */
class LocalProfileDatabaseTest {

    @Test
    void productionDatabaseInEnvFileIsBlankedByLocalProfile(@TempDir Path directory) throws Exception {
        Files.write(directory.resolve(".env"), List.of(
                "LOGLINE_DB_URL=jdbc:postgresql://prod-db.example.invalid:5432/logline",
                "LOGLINE_DB_USERNAME=prod_user",
                "LOGLINE_DB_PASSWORD=fake-prod-password"));

        String output = run(directory);

        // .env를 실제로 읽었는지 먼저 확인한다.
        assertThat(output).contains("VALUE LOGLINE_DB_URL=[jdbc:postgresql://prod-db.example.invalid");
        assertThat(output).contains(
                "VALUE spring.datasource.url=[]",
                "VALUE spring.datasource.username=[]",
                "VALUE spring.datasource.password=[]");
    }

    private static String run(Path directory) throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dstdout.encoding=UTF-8", "testsupport.PrintLocalDatasource");
        builder.environment().keySet().removeIf(name -> name.startsWith("LOGLINE_") || name.startsWith("SPRING_"));
        builder.environment().put("CLASSPATH", System.getProperty("java.class.path"));
        builder.directory(directory.toFile());
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).as(output).isZero();
        return output;
    }
}
