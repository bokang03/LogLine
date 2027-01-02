package com.logline.global.site;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.AppTest;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.selenium.BrowserWebDriverContainer;
import org.testcontainers.utility.DockerImageName;
import testsupport.ProbeControllers;

/** E6과 두 주소의 화면을 Chromium 컨테이너에서 확인한다. 두 시험용 이름을 같은 앱에 연결한다. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ProbeControllers.class)
class BrowserIsolationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    private static final List<String> EXTERNAL_REQUESTS = new CopyOnWriteArrayList<>();
    private static HttpServer externalServer;

    @BeforeAll
    static void startExternalServer() throws Exception {
        externalServer = HttpServer.create(new InetSocketAddress(0), 0);
        externalServer.createContext("/", exchange -> {
            EXTERNAL_REQUESTS.add(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        externalServer.start();
    }

    @AfterAll
    static void stop() {
        externalServer.stop(0);
        POSTGRES.stop();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            String[] pair = setting.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    int port;

    @Test
    void hostileStylesheetCannotCoverHeaderOrReportLinksAndBothAddressesOpen() throws Exception {
        int externalPort = externalServer.getAddress().getPort();
        org.testcontainers.Testcontainers.exposeHostPorts(port, externalPort);
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--disable-features=HttpsUpgrades", "--window-size=1200,800",
                "--host-resolver-rules="
                        + "MAP " + BLOG_HOST + " host.testcontainers.internal:" + port + ","
                        + "MAP " + APP_HOST + " host.testcontainers.internal:" + port + ","
                        + "MAP evil.test host.testcontainers.internal:" + externalPort);

        try (BrowserWebDriverContainer chromium = new BrowserWebDriverContainer(
                DockerImageName.parse("selenium/standalone-chromium:156.0")
                        .asCompatibleSubstituteFor("selenium/standalone-chrome"))) {
            chromium.start();
            RemoteWebDriver driver = new RemoteWebDriver(chromium.getSeleniumAddress(), options);
            try {
                driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(30));
                // 작업 화면은 React가 그린 뒤에 보인다.
                driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(10));
                // 브라우저가 외부 서버에 닿을 수 있어야 아래의 "요청 0건"이 뜻이 있다.
                driver.get("http://evil.test/reachable");
                assertThat(EXTERNAL_REQUESTS).contains("/reachable");
                EXTERNAL_REQUESTS.clear();

                driver.get("http://" + APP_HOST + "/");
                // 로그인하지 않았으므로 내 글을 거쳐 로그인 화면이 열린다.
                assertThat(driver.findElement(By.tagName("h1")).getText()).isEqualTo("로그인");
                assertThat(driver.getCurrentUrl()).isEqualTo("http://" + APP_HOST + "/login");
                driver.get("http://" + BLOG_HOST + "/");
                assertThat(driver.findElement(By.tagName("h1")).getText()).isEqualTo("LogLine");

                driver.get("http://" + BLOG_HOST + "/test/blog/hostile");
                WebElement host = driver.findElement(By.cssSelector(".ll-user > div"));
                WebElement article = host.getShadowRoot().findElement(By.cssSelector("article"));
                // 덮으려는 CSS가 실제로 적용됐는지 확인한다.
                assertThat(host.getCssValue("position")).isEqualTo("fixed");
                assertThat(article.getCssValue("position")).isEqualTo("fixed");
                assertThat(host.getRect().getWidth()).isGreaterThan(2000);

                for (String selector : List.of(".ll-header a:first-child", ".ll-header .ll-report",
                        ".ll-footer .ll-report")) {
                    WebElement link = driver.findElement(By.cssSelector(selector));
                    driver.executeScript("arguments[0].scrollIntoView({block: 'nearest'})", link);
                    Object onTop = driver.executeScript("const r = arguments[0].getBoundingClientRect();"
                            + "return document.elementFromPoint(r.x + r.width / 2, r.y + r.height / 2)"
                            + " === arguments[0];", link);
                    assertThat(onTop).as(selector).isEqualTo(true);
                    // 실제 클릭이 그 링크에 닿는지 본다. 이동은 막는다.
                    driver.executeScript("window.clicked = null; arguments[0].addEventListener('click',"
                            + " e => { e.preventDefault(); window.clicked = e.target.getAttribute('href'); });", link);
                    link.click();
                    assertThat(driver.executeScript("return window.clicked")).as(selector)
                            .isEqualTo(link.getDomAttribute("href"));
                }
                assertThat(driver.findElement(By.cssSelector(".ll-header .ll-report")).getDomAttribute("href"))
                        .isEqualTo("https://" + APP_HOST + "/reports/new?target=/test/blog/hostile");
                Thread.sleep(500);
                assertThat(EXTERNAL_REQUESTS).isEmpty();
            } finally {
                driver.quit();
            }
        }
    }
}
