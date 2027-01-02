package com.logline.domain.post.sanitizer;

import static com.logline.domain.post.sanitizer.Attacks.KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.global.exception.rule.RuleViolation;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.testcontainers.selenium.BrowserWebDriverContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * E2. 정화 결과를 설계 1.3의 구조(선언형 Shadow DOM)에 넣고 <b>CSP 없이</b> 실제 Chromium에서 연다.
 * 정화기만으로 스크립트가 실행되지 않고 밖으로 요청이 나가지 않아야 한다. 같은 방법으로 정화하지 않은
 * 문서를 열어 실행과 요청이 실제로 잡히는지도 본다.
 */
class SanitizedInBrowserTest {

    private static final Pattern REQUEST = Pattern.compile(
            "\"method\":\"Network\\.requestWillBeSent\".*?\"request\":\\{.*?\"url\":\"([^\"]*)\"");
    private static final byte[] PIXEL = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

    private record Seen(long ran, long hosts, long scripts, List<String> requests) {
    }

    @Test
    void nothingRunsAndNothingIsRequestedWithoutACsp() throws Exception {
        OwaspBodySanitizer sanitizer = new OwaspBodySanitizer();
        List<String> inputs = new ArrayList<>(Attacks.ALL);
        Random random = new Random(1234L);
        for (int i = 0; i < 2_000; i++) {
            inputs.add(Fuzz.document(random));
        }
        List<String> sanitized = new ArrayList<>();
        for (String input : inputs) {
            try {
                sanitized.add(sanitizer.sanitize(input, Set.of(KEY)).body().html());
            } catch (RuleViolation rejected) {
                // 저장되지 않는 것은 화면에 나가지 않는다.
            }
        }
        List<String> raw = List.of("<img src=x1 onerror=alert(1)>", "<img src=//evil.test/a.png>",
                "<img src=https://secure.evil.test/b.png>", "<a href=\"javascript:alert(1)\">x</a>",
                "<div style=\"background-image:url(//evil.test/c.png);width:1px;height:1px\">x</div>");

        Map<String, String> pages = Map.of("/clean", page(sanitized), "/raw", page(raw));
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            String html = pages.get(exchange.getRequestURI().getPath());
            // 없는 파일은 404에 빈 내용이어야 onerror가 실행될 수 있다.
            boolean found = html != null || exchange.getRequestURI().getPath().equals("/i/" + KEY);
            byte[] body = html != null ? html.getBytes(StandardCharsets.UTF_8) : found ? PIXEL : new byte[0];
            exchange.getResponseHeaders().set("Content-Type", html == null ? "image/png" : "text/html; charset=utf-8");
            exchange.sendResponseHeaders(found ? 200 : 404, found ? body.length : -1);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            org.testcontainers.Testcontainers.exposeHostPorts(port);
            ChromeOptions options = new ChromeOptions();
            options.addArguments("--disable-features=HttpsUpgrades",
                    "--host-resolver-rules=MAP * host.testcontainers.internal:" + port);
            options.setCapability("goog:loggingPrefs", Map.of("performance", "ALL"));
            try (BrowserWebDriverContainer chromium = new BrowserWebDriverContainer(
                    DockerImageName.parse("selenium/standalone-chromium:156.0")
                            .asCompatibleSubstituteFor("selenium/standalone-chrome"))) {
                chromium.start();
                RemoteWebDriver driver = new RemoteWebDriver(chromium.getSeleniumAddress(), options);
                try {
                    driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(60));
                    driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(60));

                    Seen control = open(driver, "/raw", raw.size());
                    assertThat(control.ran()).as("정화하지 않으면 실행이 잡힌다").isGreaterThanOrEqualTo(2);
                    assertThat(control.requests()).as("정화하지 않으면 요청이 잡힌다")
                            .contains("http://evil.test/a.png", "https://secure.evil.test/b.png",
                                    "http://evil.test/c.png");

                    Seen seen = open(driver, "/clean", sanitized.size());
                    System.out.println("browser documents=" + seen.hosts() + " ran=" + seen.ran() + " scripts="
                            + seen.scripts() + " requests=" + seen.requests().stream().distinct().toList());
                    assertThat(seen.hosts()).isEqualTo(sanitized.size());
                    assertThat(seen.ran()).isZero();
                    assertThat(seen.scripts()).isZero();
                    assertThat(seen.requests()).isNotEmpty().allMatch(url -> url.equals("http://page.test/clean")
                            || url.equals("http://page.test/i/" + KEY) || url.equals("http://page.test/favicon.ico"));
                } finally {
                    driver.quit();
                }
            }
        } finally {
            server.stop(0);
        }
    }

    private static String page(List<String> bodies) {
        StringBuilder page = new StringBuilder("<!doctype html><meta charset=utf-8><title>t</title>"
                + "<script>window.ran=0;window.alert=()=>{window.ran++}</script>");
        for (String body : bodies) {
            page.append("<main class=ll-user><div><template shadowrootmode=\"open\"><article>")
                    .append(body)
                    .append("</article></template><p>fallback</p></div></main>\n");
        }
        return page.toString();
    }

    private static Seen open(RemoteWebDriver driver, String path, int documents) throws InterruptedException {
        driver.get("http://page.test" + path);
        // 사용자가 누르고 올려 보는 것까지 한다. 링크로 화면이 넘어가는 것만 막는다.
        driver.executeScript("""
                for (const host of document.querySelectorAll('main > div')) {
                  const root = host.shadowRoot;
                  if (!root) continue;
                  root.addEventListener('click', e => {
                    const a = e.composedPath().find(n => n.tagName === 'A');
                    if (a && !a.protocol.startsWith('javascript')) e.preventDefault();
                  }, true);
                  for (const element of root.querySelectorAll('*')) {
                    for (const type of ['mouseover', 'focus', 'toggle']) element.dispatchEvent(new Event(type));
                    if (element.tagName === 'A' || element.tagName === 'SUMMARY') element.click();
                  }
                }""");
        Thread.sleep(3_000);
        List<String> requests = new ArrayList<>();
        for (LogEntry entry : driver.manage().logs().get("performance")) {
            Matcher request = REQUEST.matcher(entry.getMessage());
            if (request.find() && request.group(1).startsWith("http")) {
                requests.add(request.group(1));
            }
        }
        return new Seen((Long) driver.executeScript("return window.ran"),
                (Long) driver.executeScript(
                        "return [...document.querySelectorAll('main > div')].filter(d => d.shadowRoot).length"),
                (Long) driver.executeScript("return [...document.querySelectorAll('main > div')]"
                        + ".reduce((n, d) => n + d.shadowRoot.querySelectorAll('script').length, 0)"),
                requests);
    }
}
