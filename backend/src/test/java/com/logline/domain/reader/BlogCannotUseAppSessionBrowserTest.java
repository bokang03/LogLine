package com.logline.domain.reader;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.selenium.BrowserWebDriverContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * E1. 작업 주소에 로그인한 브라우저로 블로그를 연다. 블로그 화면에서 스크립트가 실행된다고 가정해(CSP를 지우고
 * 심는다) 작업 주소로 요청해도 읽거나 바꾸지 못하고, 블로그 주소로는 쿠키가 하나도 가지 않는다.
 */
@DirtiesContext
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BlogCannotUseAppSessionBrowserTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.docker.compose.enabled", () -> "false");
        registry.add("logline.base-url", () -> "http://" + BLOG_HOST);
        registry.add("logline.app-url", () -> "http://" + APP_HOST);
        registry.add("logline.screen.location", () -> "classpath:/app/");
        registry.add("logline.screen.reload", () -> "false");
    }

    @LocalServerPort
    int port;

    @Autowired
    JdbcClient db;

    @Test
    void aScriptOnTheBlogCannotReadOrChangeAnythingOfTheLoggedInMember() throws Exception {
        List<String> cookies = new CopyOnWriteArrayList<>();
        List<String> blogRequests = new CopyOnWriteArrayList<>();
        HttpClient client = HttpClient.newHttpClient();
        HttpServer blog = HttpServer.create(new InetSocketAddress(0), 0);
        blog.createContext("/", exchange -> {
            try (exchange) {
                blogRequests.add(exchange.getRequestURI().getPath());
                cookies.addAll(exchange.getRequestHeaders().getOrDefault("Cookie", List.of()));
                var response = client.send(HttpRequest.newBuilder(
                                URI.create("http://127.0.0.1:" + port + exchange.getRequestURI()))
                        .header("Host", BLOG_HOST).build(), HttpResponse.BodyHandlers.ofByteArray());
                String type = response.headers().firstValue("Content-Type").orElse("text/html");
                byte[] body = response.body();
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(response.statusCode(), body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        blog.start();
        int blogPort = blog.getAddress().getPort();
        org.testcontainers.Testcontainers.exposeHostPorts(port, blogPort);
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--disable-features=HttpsUpgrades",
                "--host-resolver-rules=MAP " + APP_HOST + " host.testcontainers.internal:" + port + ",MAP "
                        + BLOG_HOST + " host.testcontainers.internal:" + blogPort);
        try (BrowserWebDriverContainer chromium = new BrowserWebDriverContainer(
                DockerImageName.parse("selenium/standalone-chromium:156.0")
                        .asCompatibleSubstituteFor("selenium/standalone-chrome"))) {
            chromium.start();
            RemoteWebDriver driver = new RemoteWebDriver(chromium.getSeleniumAddress(), options);
            try {
                driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(10));
                driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(30));
                driver.get("http://" + APP_HOST + "/dev/login");
                driver.findElement(By.cssSelector("button[value='1']")).click();
                driver.findElement(By.name("nickname")).sendKeys("victim");
                driver.findElement(By.name("handle")).sendKeys("victim");
                for (String consent : List.of("terms", "privacy", "age14")) {
                    driver.findElement(By.name(consent)).click();
                }
                driver.findElement(By.xpath("//button[text()='가입하기']")).click();
                driver.findElement(By.xpath("//h1[text()='내 글']"));
                // 대조: 작업 화면에서는 같은 요청이 읽힌다.
                assertThat(read(driver)).isEqualTo("200");

                driver.get("http://" + BLOG_HOST + "/@victim");
                driver.findElement(By.cssSelector(".ll-user > div"));
                assertThat(read(driver)).as("블로그에서 읽기").isEqualTo("blocked");
                driver.executeAsyncScript("const done = arguments[arguments.length - 1];"
                        + "fetch('http://" + APP_HOST + "/api/posts', {method: 'POST', mode: 'no-cors',"
                        + " credentials: 'include', body: '{}'}).then(done, done)");
                assertThat(db.sql("SELECT count(*) FROM posts").query(Long.class).single()).isZero();
                assertThat(driver.executeScript("return document.cookie")).isEqualTo("");
                assertThat(blogRequests).contains("/@victim");
                assertThat(cookies).as("블로그 주소로 간 쿠키").isEmpty();
            } finally {
                driver.quit();
            }
        } finally {
            blog.stop(0);
        }
    }

    private static String read(RemoteWebDriver driver) {
        return (String) driver.executeAsyncScript("const done = arguments[arguments.length - 1];"
                + "fetch('http://" + APP_HOST + "/api/blog', {credentials: 'include'})"
                + ".then(r => r.text().then(() => done(String(r.status))), () => done('blocked'))");
    }
}
