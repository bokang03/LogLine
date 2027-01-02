package com.logline.domain.reader;

import static com.logline.AppTest.BLOG_HOST;
import static com.logline.domain.post.sanitizer.Attacks.KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.domain.post.sanitizer.Attacks;
import com.logline.domain.post.sanitizer.Fuzz;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.selenium.BrowserWebDriverContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/**
 * E2. 정화기를 우회하려는 문서를 실제 글로 저장하고, 실제 화면 틀이 만든 블로그 화면을 <b>CSP를 지우고</b>
 * Chromium에서 연다. 스크립트가 실행되지 않고 블로그 주소 밖으로 요청이 나가지 않아야 한다.
 */
@TestPropertySource(properties = "logline.reader.miss-limit=100000")
class ReaderInBrowserTest extends ReaderTestBase {

    private static final Pattern REQUEST = Pattern.compile(
            "\"method\":\"Network\\.requestWillBeSent\".*?\"request\":\\{.*?\"url\":\"([^\"]*)\"");
    private static final String TRAP = "<script id=trap>window.ran=0;window.alert=window.confirm=window.prompt="
            + "()=>{window.ran++}</script>";
    private static final List<String> HOSTILE = List.of("<script>alert(1)</script>",
            "\"><img src=x onerror=alert(1)>", "</title><script>alert(1)</script>",
            "</template></div><script>alert(1)</script>", "<img src=//evil.test/t.png>");

    @Test
    void realPagesRunNothingAndRequestNothingOutsideTheBlogWithoutACsp() throws Exception {
        ApiClient owner = member("s1", "writer");
        String key = upload(owner);
        List<String> inputs = new ArrayList<>(Attacks.ALL);
        Random random = new Random(4321L);
        for (int i = 0; i < 100; i++) {
            inputs.add(Fuzz.document(random));
        }
        List<Long> ids = new ArrayList<>();
        // 토큰은 한 번만 받는다. 요청마다 받으면 주소별 요청 한도에 걸린다.
        String csrf = owner.token();
        int tried = 0;
        for (String input : inputs) {
            if (++tried % 50 == 0) {
                advance(Duration.ofMinutes(61));
            }
            String hostile = HOSTILE.get(tried % HOSTILE.size());
            Map<String, Object> content = content(hostile, input.replace("/i/" + KEY, "/api/images/" + key));
            content.put("tags", List.of("\"onload=alert(1)", "<script>" + tried));
            HttpResponse<String> created = change(owner, csrf, "POST", "/api/posts", createBody(UUID.randomUUID(), content));
            if (created.statusCode() != 201) {
                assertThat(created.statusCode()).as(created.body()).isEqualTo(422);
                continue;
            }
            long id = ApiClient.json(created).get("id").asLong();
            HttpResponse<String> published = change(owner, csrf, "PUT", "/api/posts/" + id + "/publication",
                    publishBody(1, UUID.randomUUID(), "PUBLIC", content));
            if (published.statusCode() == 200) {
                ids.add(id);
            } else {
                assertThat(published.statusCode()).as(published.body()).isEqualTo(422);
            }
        }
        assertThat(ids).hasSizeGreaterThan(100);
        db.sql("UPDATE blogs SET name = ?, intro = ?").params(HOSTILE.get(3), HOSTILE.get(1)).update();

        String raw = "<!doctype html><html><head>" + TRAP + "</head><body><img src=x1 onerror=alert(1)>"
                + "<img src=//evil.test/a.png></body></html>";
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.createContext("/", exchange -> {
            try (exchange) {
                byte[] body;
                int status = 200;
                String type = "text/html; charset=utf-8";
                if (exchange.getRequestURI().getPath().equals("/raw")) {
                    body = raw.getBytes(StandardCharsets.UTF_8);
                } else {
                    var response = visit(exchange.getRequestURI().toString());
                    status = response.statusCode();
                    type = response.headers().firstValue("Content-Type").orElse(type);
                    body = type.startsWith("text/html")
                            ? text(response).replace("<head>", "<head>" + TRAP).getBytes(StandardCharsets.UTF_8)
                            : response.body();
                }
                // CSP와 다른 보안 헤더는 넘기지 않는다.
                exchange.getResponseHeaders().set("Content-Type", type);
                exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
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
                    List<String> requests = new ArrayList<>();

                    assertThat(open(driver, "/raw", requests)).as("실행이 잡힌다").isPositive();
                    assertThat(requests).as("요청이 잡힌다").contains("http://evil.test/a.png");
                    requests.clear();

                    long ran = 0;
                    for (long id : ids) {
                        ran += open(driver, "/@writer/posts/" + id, requests);
                    }
                    int lists = 0;
                    String next = "/@writer";
                    while (next != null) {
                        ran += open(driver, next, requests);
                        lists++;
                        next = (String) driver.executeScript("const a = [...document.querySelector('main > div')"
                                + ".shadowRoot.querySelectorAll('a')].find(a => a.textContent === '다음 글');"
                                + "return a ? a.getAttribute('href') : null");
                    }
                    List<String> distinct = requests.stream().distinct().toList();
                    System.out.println("real pages posts=" + ids.size() + " lists=" + lists + " ran=" + ran
                            + " requests=" + distinct.size());
                    assertThat(ran).isZero();
                    assertThat(lists).isGreaterThan(5);
                    assertThat(distinct).isNotEmpty()
                            .anyMatch(url -> url.contains("/i/" + key))
                            .allMatch(url -> url.startsWith("http://" + BLOG_HOST + "/"));
                } finally {
                    driver.quit();
                }
            }
        } finally {
            server.stop(0);
        }
    }

    private static HttpResponse<String> change(ApiClient client, String csrf, String method, String path, String json)
            throws Exception {
        return client.send(method, path, json, "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", csrf,
                "Content-Type", "application/json");
    }

    /** 화면을 열고 누르고 올려 본 뒤, 실행된 횟수를 돌려준다. 심은 것 말고는 script 요소가 없어야 한다. */
    private static long open(RemoteWebDriver driver, String path, List<String> requests) throws InterruptedException {
        driver.get("http://" + BLOG_HOST + path);
        driver.executeScript("""
                const root = document.querySelector('main > div')?.shadowRoot;
                if (!root) return;
                root.addEventListener('click', e => {
                  const a = e.composedPath().find(n => n.tagName === 'A');
                  if (a && !a.protocol.startsWith('javascript')) e.preventDefault();
                }, true);
                for (const element of root.querySelectorAll('*')) {
                  for (const type of ['mouseover', 'focus', 'toggle']) element.dispatchEvent(new Event(type));
                  if (element.tagName === 'A' || element.tagName === 'SUMMARY') element.click();
                }""");
        Thread.sleep(150);
        for (LogEntry entry : driver.manage().logs().get("performance")) {
            Matcher request = REQUEST.matcher(entry.getMessage());
            if (request.find() && request.group(1).startsWith("http")) {
                requests.add(request.group(1));
            }
        }
        if (!path.equals("/raw")) {
            assertThat((Long) driver.executeScript("const root = document.querySelector('main > div')?.shadowRoot;"
                    + "return [...document.scripts].filter(s => s.id !== 'trap').length"
                    + " + (root ? root.querySelectorAll('script').length : 100)")).as(path).isZero();
        }
        return (Long) driver.executeScript("return window.ran");
    }
}
