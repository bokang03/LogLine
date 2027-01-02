package com.logline.global.web;

import static com.logline.AppTest.APP_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.AppTest;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.logging.Level;
import java.util.zip.CRC32;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.logging.LoggingPreferences;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.selenium.BrowserWebDriverContainer;
import org.testcontainers.utility.DockerImageName;

/** 배포 파일을 실제로 켠다. R9(편집기는 아직 없음)와 화면 파일이 없는 배포 파일. */
class JarScreenTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Test
    void screenInTheJarRunsUnderTheContentSecurityPolicy(@TempDir Path directory) throws Exception {
        int port = freePort();
        Path log = directory.resolve("app.log");
        Process app = start(Path.of(System.getProperty("logline.test.boot-jar")), port, directory, log);
        try {
            awaitPort(port, app, log);
            org.testcontainers.Testcontainers.exposeHostPorts(port);
            ChromeOptions options = new ChromeOptions();
            options.addArguments("--disable-features=HttpsUpgrades",
                    "--host-resolver-rules=MAP " + APP_HOST + " host.testcontainers.internal:" + port);
            LoggingPreferences logs = new LoggingPreferences();
            logs.enable(LogType.BROWSER, Level.ALL);
            options.setCapability("goog:loggingPrefs", logs);

            try (BrowserWebDriverContainer chromium = new BrowserWebDriverContainer(
                    DockerImageName.parse("selenium/standalone-chromium:156.0")
                            .asCompatibleSubstituteFor("selenium/standalone-chrome"))) {
                chromium.start();
                RemoteWebDriver driver = new RemoteWebDriver(chromium.getSeleniumAddress(), options);
                try {
                    driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(10));
                    driver.get("http://" + APP_HOST + "/posts");
                    assertThat(driver.findElement(By.tagName("h1")).getText()).isEqualTo("로그인");
                    // 스타일시트가 막히지 않고 적용됐다.
                    assertThat(driver.findElement(By.tagName("body")).getCssValue("line-height")).isNotEqualTo("normal");
                    driver.get("http://" + APP_HOST + "/posts/none/none");
                    assertThat(driver.findElement(By.tagName("h1")).getText()).isEqualTo("없는 화면이에요");
                    assertThat(violations(driver)).isEmpty();

                    // 위반이 있으면 실제로 기록되는지 확인한다.
                    driver.executeScript("const s = document.createElement('script'); s.textContent = '1';"
                            + "document.body.appendChild(s);");
                    assertThat(violations(driver)).isNotEmpty();
                } finally {
                    driver.quit();
                }
            }
        } finally {
            stop(app);
        }
    }

    @Test
    void jarWithoutIndexHtmlDoesNotStart(@TempDir Path directory) throws Exception {
        Path jar = directory.resolve("no-screen.jar");
        copyWithout(Path.of(System.getProperty("logline.test.boot-jar")), jar, "BOOT-INF/classes/app/index.html");
        Path log = directory.resolve("app.log");
        Process app = start(jar, freePort(), directory, log);
        try {
            assertThat(app.waitFor(60, TimeUnit.SECONDS)).isTrue();
            assertThat(app.exitValue()).isEqualTo(1);
            assertThat(Files.readString(log)).contains("화면 파일이 없어 시작할 수 없습니다");
        } finally {
            stop(app);
        }
    }

    private static List<String> violations(RemoteWebDriver driver) {
        return driver.manage().logs().get(LogType.BROWSER).getAll().stream()
                .map(LogEntry::getMessage)
                .filter(message -> message.contains("Content Security Policy"))
                .toList();
    }

    private static Process start(Path jar, int port, Path directory, Path log) throws IOException {
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Dstdout.encoding=UTF-8", "-jar", jar.toString(),
                "--server.port=" + port,
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword()));
        Arrays.stream(AppTest.EXTERNAL_SETTINGS).map(setting -> "--" + setting).forEach(command::add);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().keySet().removeIf(name -> name.startsWith("LOGLINE_") || name.startsWith("SPRING_"));
        return builder.directory(directory.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
    }

    private static void stop(Process app) throws InterruptedException {
        app.destroy();
        if (!app.waitFor(20, TimeUnit.SECONDS)) {
            app.destroyForcibly().waitFor();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void awaitPort(int port, Process app, Path log) throws Exception {
        for (int attempt = 0; attempt < 120 && app.isAlive(); attempt++) {
            try (Socket socket = new Socket("127.0.0.1", port)) {
                return;
            } catch (IOException notYet) {
                Thread.sleep(500);
            }
        }
        throw new AssertionError("배포 파일이 열리지 않음: " + Files.readString(log, StandardCharsets.UTF_8));
    }

    /** 압축하지 않은 항목(BOOT-INF/lib)은 크기와 CRC를 그대로 써야 실행된다. */
    private static void copyWithout(Path source, Path target, String excluded) throws IOException {
        try (JarFile in = new JarFile(source.toFile());
                OutputStream file = Files.newOutputStream(target);
                JarOutputStream out = new JarOutputStream(file)) {
            for (JarEntry entry : in.stream().filter(entry -> !entry.getName().equals(excluded)).toList()) {
                byte[] bytes = in.getInputStream(entry).readAllBytes();
                JarEntry copy = new JarEntry(entry.getName());
                if (entry.getMethod() == JarEntry.STORED) {
                    CRC32 crc = new CRC32();
                    crc.update(bytes);
                    copy.setMethod(JarEntry.STORED);
                    copy.setSize(bytes.length);
                    copy.setCrc(crc.getValue());
                }
                out.putNextEntry(copy);
                out.write(bytes);
                out.closeEntry();
            }
        }
    }
}
