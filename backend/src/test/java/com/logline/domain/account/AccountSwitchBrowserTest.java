package com.logline.domain.account;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;

import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WindowType;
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
 * 한 브라우저의 다른 탭에서 계정을 바꾼 뒤 앞 탭에서 저장해도 누구의 블로그도 바뀌지 않는다(설계 4.6).
 * 개발용 로그인을 쓰려고 local 프로필로 켜고, 컨테이너의 브라우저가 http로 닿게 주소만 바꾼다.
 */
@DirtiesContext
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AccountSwitchBrowserTest {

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

    private RemoteWebDriver driver;

    private interface Steps {
        void run() throws Exception;
    }

    @BeforeEach
    void emptyDatabase() {
        db.sql("TRUNCATE users, retired_handles CASCADE").update();
    }

    private void inBrowser(Steps steps) throws Exception {
        org.testcontainers.Testcontainers.exposeHostPorts(port);
        ChromeOptions options = new ChromeOptions();
        options.addArguments("--disable-features=HttpsUpgrades", "--window-size=1200,900",
                "--host-resolver-rules=MAP " + APP_HOST + " host.testcontainers.internal:" + port);

        try (BrowserWebDriverContainer chromium = new BrowserWebDriverContainer(
                DockerImageName.parse("selenium/standalone-chromium:156.0")
                        .asCompatibleSubstituteFor("selenium/standalone-chrome"))) {
            chromium.start();
            driver = new RemoteWebDriver(chromium.getSeleniumAddress(), options);
            try {
                driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(30));
                driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(10));

                steps.run();
            } finally {
                driver.quit();
            }
        }
    }

    @Test
    void savingInATabAfterAnotherTabSwitchedAccountsChangesNothing() throws Exception {
        inBrowser(() -> {
                signUp("2", "account_b");
                click("로그아웃");
                heading("로그인");
                signUp("1", "account_a");
                driver.get("http://" + APP_HOST + "/blog/settings");
                driver.findElement(By.name("intro")).sendKeys("A가 적은 소개");
                String first = driver.getWindowHandle();

                driver.switchTo().newWindow(WindowType.TAB);
                devLogin("2");
                heading("내 글");

                driver.switchTo().window(first);
                click("저장");
                Thread.sleep(2_000);
                click("저장");
                Thread.sleep(2_000);

                SoftAssertions.assertSoftly(softly -> {
                    softly.assertThat(intro("account_a")).as("A의 블로그 소개").isEmpty();
                    softly.assertThat(intro("account_b")).as("B의 블로그 소개").isEmpty();
                    softly.assertThat(driver.findElement(By.name("intro")).getDomProperty("value"))
                            .as("남아 있는 입력").isEqualTo("A가 적은 소개");
                    softly.assertThat(driver.findElement(By.cssSelector("main a")).getText())
                            .as("화면의 주소").isEqualTo("@account_a");
                    softly.assertThat(driver.findElement(By.tagName("body")).getText())
                            .as("안내").contains("다른 계정으로 로그인되어 있어요. 새로고침해 주세요.");
                });
        });
    }

    /** 저장하지 않고 앞 탭으로 돌아와 다시 읽기만 해도 다른 계정의 것은 화면에 들어오지 않는다. */
    @Test
    void returningToATabAfterAnotherTabSwitchedShowsNothingOfTheOtherAccount() throws Exception {
        inBrowser(() -> {
            signUp("2", "account_b");
            driver.get("http://" + APP_HOST + "/blog/settings");
            driver.findElement(By.name("name")).clear();
            driver.findElement(By.name("name")).sendKeys("B의 블로그 이름");
            driver.findElement(By.name("intro")).sendKeys("B가 적은 소개");
            click("저장");
            await(() -> intro("account_b").equals("B가 적은 소개"));
            click("로그아웃");
            heading("로그인");
            signUp("1", "account_a");
            driver.get("http://" + APP_HOST + "/blog/settings");
            driver.findElement(By.name("intro"));
            String first = driver.getWindowHandle();

            driver.switchTo().newWindow(WindowType.TAB);
            devLogin("2");
            heading("내 글");

            driver.switchTo().window(first);
            // 탭으로 돌아온 것을 알리고, 화면을 오가 블로그를 다시 읽게 한다.
            driver.executeScript("window.dispatchEvent(new Event('visibilitychange'))");
            driver.findElement(By.linkText("계정")).click();
            heading("계정");
            Thread.sleep(2_000);
            String account = driver.findElement(By.tagName("body")).getText();
            driver.findElement(By.linkText("블로그 설정")).click();
            heading("블로그 설정");
            Thread.sleep(2_000);

            SoftAssertions.assertSoftly(softly -> {
                softly.assertThat(account).as("계정 화면").doesNotContain("account_b");
                softly.assertThat(driver.findElement(By.name("name")).getDomProperty("value"))
                        .as("이름").isNotEqualTo("B의 블로그 이름");
                softly.assertThat(driver.findElement(By.name("intro")).getDomProperty("value"))
                        .as("소개").isNotEqualTo("B가 적은 소개");
                softly.assertThat(driver.findElement(By.cssSelector("main a")).getText())
                        .as("화면의 주소").isEqualTo("@account_a");
                softly.assertThat(driver.findElement(By.tagName("body")).getText())
                        .as("안내").contains("다른 계정으로 로그인되어 있어요. 새로고침해 주세요.");
            });
        });
    }

    private String intro(String handle) {
        return db.sql("SELECT intro FROM blogs WHERE handle = :handle").param("handle", handle)
                .query(String.class).single();
    }

    private void devLogin(String user) {
        driver.get("http://" + APP_HOST + "/dev/login");
        driver.findElement(By.cssSelector("button[value='" + user + "']")).click();
    }

    private void signUp(String user, String handle) throws InterruptedException {
        devLogin(user);
        driver.findElement(By.name("nickname")).sendKeys(handle);
        driver.findElement(By.name("handle")).sendKeys(handle);
        for (String consent : List.of("terms", "privacy", "age14")) {
            driver.findElement(By.name(consent)).click();
        }
        click("가입하기");
        heading("내 글");
    }

    private void click(String button) {
        driver.findElement(By.xpath("//button[text()='" + button + "']")).click();
    }

    private void heading(String text) throws InterruptedException {
        await(() -> driver.findElements(By.xpath("//h1[text()='" + text + "']")).size() == 1);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > until) {
                throw new AssertionError("기다리던 화면이 열리지 않았습니다.");
            }
            Thread.sleep(100);
        }
    }
}
