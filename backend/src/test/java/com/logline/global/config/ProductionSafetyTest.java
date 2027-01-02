package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.AppTest;
import com.logline.LogLineApplication;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

/** E22. 필수 운영 설정이 없으면 시작하지 않고, bootJar에 개발용 코드와 템플릿이 없다. */
class ProductionSafetyTest {

    private static final String[] DATABASE_SETTINGS = {
        // 접속할 수 없는 주소. 설정 검사가 DB 접속보다 먼저여야 한다.
        "spring.datasource.url=jdbc:postgresql://127.0.0.1:1/none",
        "spring.datasource.username=nobody",
        "spring.datasource.password=nothing"
    };

    static List<String> requiredNames() {
        return Stream.concat(Arrays.stream(AppTest.EXTERNAL_SETTINGS), Arrays.stream(DATABASE_SETTINGS))
                .map(setting -> setting.substring(0, setting.indexOf('=')))
                .toList();
    }

    @ParameterizedTest
    @MethodSource("requiredNames")
    void doesNotStartWhenOneSettingIsMissing(String missing) {
        String variable = missing.startsWith("spring.datasource.")
                ? "LOGLINE_DB_" + missing.substring(missing.lastIndexOf('.') + 1).toUpperCase()
                : missing.replace("logline.kakao", "kakao").replace("logline.google", "google")
                        .replace('.', '_').replace('-', '_').toUpperCase();

        assertThatThrownBy(() -> start(without(missing)))
                .hasStackTraceContaining("필수 운영 설정이 없습니다: " + variable);
        // 빈 값도 없는 것으로 본다.
        List<String> blank = without(missing);
        blank.add("--" + missing + "=");
        assertThatThrownBy(() -> start(blank)).hasStackTraceContaining(variable);
    }

    @Test
    void doesNotStartWithPlainHttpBaseUrl() {
        List<String> arguments = without("logline.base-url");
        arguments.add("--logline.base-url=http://logline.test");

        assertThatThrownBy(() -> start(arguments)).hasStackTraceContaining("https");
    }

    @ParameterizedTest
    @CsvSource({
        "logline.app-url, http://app.logline.test, LOGLINE_APP_URL",
        "logline.app-url, https://logline.test, 호스트가 달라야",
        "logline.app-url, https://LOGLINE.test:8443, 호스트가 달라야",
        "logline.signing-key, c2hvcnQ=, LOGLINE_SIGNING_KEY",
        "logline.signing-key, not-base64!, LOGLINE_SIGNING_KEY",
        "logline.s3.endpoint, storage.logline.test, LOGLINE_S3_ENDPOINT",
        "logline.base-url, https://logline.test/blog, LOGLINE_BASE_URL",
        "logline.base-url, https://logline.test., LOGLINE_BASE_URL",
        "logline.base-url, https://user@logline.test, LOGLINE_BASE_URL",
        "logline.app-url, https://app.logline.test?a=1, LOGLINE_APP_URL",
        "logline.app-url, https://app.logline.test#part, LOGLINE_APP_URL"
    })
    void doesNotStartWithInvalidValue(String name, String value, String message) {
        List<String> arguments = without(name);
        arguments.add("--" + name + "=" + value);

        assertThatThrownBy(() -> start(arguments)).hasStackTraceContaining(message);
    }

    @Test
    void packagedJarDoesNotStartWithoutSettingsEvenWithLocalProfile() throws Exception {
        for (String profile : List.of("", "local")) {
            ProcessBuilder builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Dstdout.encoding=UTF-8", "-jar", bootJar().toString(),
                    "--spring.profiles.active=" + profile);
            builder.environment().keySet().removeIf(
                    name -> name.startsWith("LOGLINE_") || name.startsWith("SPRING_"));
            builder.environment().keySet().removeIf(
                    name -> name.startsWith("KAKAO_") || name.startsWith("GOOGLE_"));
            builder.directory(Path.of("").toAbsolutePath().toFile());
            builder.redirectErrorStream(true);
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

            assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
            assertThat(process.exitValue()).as("profile=" + profile).isEqualTo(1);
            assertThat(output).contains("필수 운영 설정이 없습니다", "LOGLINE_BASE_URL", "LOGLINE_DB_URL");
        }
    }

    @Test
    void bootJarHasNoDevelopmentFiles() throws IOException {
        assertThat(developmentEntries(bootJar())).isEmpty();
        // 검사 대상이 비어 있어 통과한 것이 아닌지 확인한다.
        assertThat(localFiles()).contains("com/logline/dev/LocalEnvironment.class", "application-local.yml");
    }

    /** E25. React 결과물이 app/에 있고, 인라인 스크립트 없이 해시가 붙은 JS를 가리킨다. */
    @Test
    void bootJarContainsTheReactBuild() throws IOException {
        try (JarFile jar = new JarFile(bootJar().toFile())) {
            JarEntry index = jar.getJarEntry("BOOT-INF/classes/app/index.html");
            assertThat(index).isNotNull();
            String html = new String(jar.getInputStream(index).readAllBytes(), StandardCharsets.UTF_8);
            Matcher script = Pattern.compile("<script[^>]*\\ssrc=\"/(assets/app/index-[\\w-]{8}\\.js)\"[^>]*></script>")
                    .matcher(html);

            assertThat(script.find()).as(html).isTrue();
            assertThat(jar.getJarEntry("BOOT-INF/classes/app/" + script.group(1))).isNotNull();
            assertThat(html.split("<script", -1)).as("script 태그는 하나").hasSize(2);
            assertThat(html).as("인라인 style은 CSP가 막는다").doesNotContain("<style");
        }
    }

    @Test
    void inspectionCatchesDevelopmentFiles(@TempDir Path directory) throws IOException {
        List<String> planted = List.of(
                "BOOT-INF/classes/com/logline/dev/DevLoginController.class",
                "BOOT-INF/classes/templates/dev/login.html",
                "BOOT-INF/classes/application-local.yml",
                "BOOT-INF/lib/spring-boot-docker-compose-4.2.1.jar",
                "BOOT-INF/classes/.env",
                "BOOT-INF/classes/app/node_modules/react/index.js",
                "BOOT-INF/classes/app/assets/app/index-abcdefgh.js.map",
                "BOOT-INF/classes/app/src/App.tsx");
        Path jar = directory.resolve("planted.jar");
        try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file)) {
            for (String name : planted) {
                out.putNextEntry(new JarEntry(name));
                out.closeEntry();
            }
            out.putNextEntry(new JarEntry("BOOT-INF/classes/templates/home.html"));
            out.closeEntry();
        }

        assertThat(developmentEntries(jar)).containsExactlyElementsOf(planted);
    }

    /** dev 패키지, /dev/ 템플릿, local 소스 세트의 파일, Docker Compose 지원 라이브러리. */
    private static List<String> developmentEntries(Path jar) throws IOException {
        List<String> localFiles = localFiles();
        try (JarFile file = new JarFile(jar.toFile())) {
            return file.stream()
                    .filter(entry -> !entry.isDirectory())
                    .map(JarEntry::getName)
                    .filter(name -> {
                        if (name.startsWith("BOOT-INF/lib/")) {
                            return name.startsWith("BOOT-INF/lib/spring-boot-docker-compose");
                        }
                        return name.contains("/dev/")
                                || name.contains("node_modules/")
                                || name.matches(".*\\.(map|ts|tsx)")
                                || name.substring(name.lastIndexOf('/') + 1).startsWith(".env")
                                || localFiles.contains(name.replaceFirst("^BOOT-INF/classes/", ""));
                    })
                    .toList();
        }
    }

    private static List<String> localFiles() throws IOException {
        List<String> files = new ArrayList<>();
        for (String directory : System.getProperty("logline.test.local-output").split(java.io.File.pathSeparator)) {
            Path root = Path.of(directory);
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> paths = Files.walk(root)) {
                paths.filter(Files::isRegularFile)
                        .forEach(path -> files.add(root.relativize(path).toString().replace('\\', '/')));
            }
        }
        return files;
    }

    private static Path bootJar() {
        return Path.of(System.getProperty("logline.test.boot-jar"));
    }

    private static List<String> without(String missing) {
        return new ArrayList<>(Stream.concat(
                        Arrays.stream(AppTest.EXTERNAL_SETTINGS), Arrays.stream(DATABASE_SETTINGS))
                .filter(setting -> !setting.startsWith(missing + "="))
                .map(setting -> "--" + setting)
                .toList());
    }

    private static void start(List<String> arguments) {
        SpringApplication application = new SpringApplication(LogLineApplication.class);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.run(arguments.toArray(String[]::new)).close();
    }
}
