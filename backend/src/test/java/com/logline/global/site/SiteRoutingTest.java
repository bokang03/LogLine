package com.logline.global.site;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.AppTest;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.ProbeControllers;

/** E17(주소 구분)과 E24(응답 헤더). */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ProbeControllers.class)
class SiteRoutingTest {

    private static final Map<String, String> BLOG_HEADERS = new LinkedHashMap<>();
    private static final Map<String, String> APP_HEADERS = new LinkedHashMap<>();

    static {
        BLOG_HEADERS.put("Content-Security-Policy", "default-src 'none'; script-src 'none'; style-src 'self'; "
                + "style-src-attr 'unsafe-inline'; img-src 'self'; font-src 'self'; base-uri 'none'; "
                + "form-action 'none'; frame-ancestors 'none'");
        BLOG_HEADERS.put("Referrer-Policy", "strict-origin-when-cross-origin");
        BLOG_HEADERS.put("X-Content-Type-Options", "nosniff");
        BLOG_HEADERS.put("Cache-Control", "private, no-store");
        APP_HEADERS.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; "
                + "style-src-attr 'unsafe-inline'; img-src 'self' blob:; font-src 'self'; connect-src 'self'; "
                + "frame-src https://logline.test; base-uri 'none'; form-action 'self'; object-src 'none'; "
                + "frame-ancestors 'none'");
        APP_HEADERS.put("Referrer-Policy", "strict-origin-when-cross-origin");
        APP_HEADERS.put("X-Content-Type-Options", "nosniff");
        APP_HEADERS.put("Cross-Origin-Opener-Policy", "same-origin");
        APP_HEADERS.put("Cache-Control", "no-store");
    }

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    @AfterAll
    static void stopDatabase() {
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

    @Autowired
    Environment environment;

    /** 경로를 꾸며도 블로그 주소에서 작업 화면과 파일이 나오지 않는다. */
    @Test
    void disguisedPathsDoNotReachTheOtherAddress() throws Exception {
        String js = link(indexHtml(), "/assets/app/index-[\\w-]{8}\\.js");
        String file = js.substring("/assets/app/".length());
        String source = expect(200, "GET", APP_HOST, js).body().substring(0, 80);
        for (String path : List.of("/posts;x=1", "/%70osts", "//posts", "/./posts", "/x/../posts", js,
                "/assets/blog/../app/" + file, "/assets/blog;/../app/" + file, "/assets/blog/..;/app/" + file,
                "/assets/blog/%2e%2e/app/" + file, "/assets/blog%2F..%2Fapp%2F" + file,
                "/assets/blog/theme-;x=1/../../app/" + file, "/app/index.html", "/app/" + js.substring(1),
                "/index.html")) {
            HttpResponse<String> response = AppTest.blog(port, path);

            // 400은 컨테이너가 앱에 넘기기 전에 거절한 것이다.
            assertThat(response.statusCode()).as(path).isIn(400, 404);
            assertThat(response.body()).as(path).doesNotContain("id=\"root\"", source);
        }
    }

    @Test
    void forwardedHeadersAreNotApplied() {
        assertThat(environment.getProperty("server.forward-headers-strategy")).isEqualTo("none");
    }

    @Test
    void blogAddressShowsIntroductionAndAppAddressGoesToPosts() throws Exception {
        HttpResponse<String> blog = expect(200, "GET", BLOG_HOST, "/");
        assertThat(blog.body()).contains("타임라인", "https://app.logline.test/reports/new?target=/");

        HttpResponse<String> app = expect(303, "GET", APP_HOST, "/");
        assertThat(app.headers().firstValue("Location").orElseThrow()).endsWith("/posts");
        expect(200, "HEAD", BLOG_HOST, "/");
    }

    /** 설계 3.10의 경로는 같은 index.html이고, 비슷한 다른 경로와 없는 파일은 404다. */
    @Test
    void screenPathsReturnTheSameIndexHtmlOnTheAppAddressOnly() throws Exception {
        String first = expect(200, "GET", APP_HOST, "/posts").body();
        assertThat(first).contains("id=\"root\"", "<noscript>", "test@logline.test")
                .doesNotContain("__LOGLINE_CONTACT__");
        for (String path : List.of("/login", "/signup", "/posts", "/posts/new", "/posts/3/edit", "/timelines",
                "/timelines/new", "/timelines/3", "/timelines/3/edit", "/blog/settings", "/account",
                "/reports/new?target=/p/x", "/admin/reports", "/admin/reports/3")) {
            HttpResponse<String> response = expect(200, "GET", APP_HOST, path);
            assertThat(response.body()).as(path).isEqualTo(first);
            assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
            expect(200, "HEAD", APP_HOST, path);
            expect(404, "GET", BLOG_HOST, path);
        }
        for (String path : List.of("/postsx", "/loginx", "/login/x", "/blog", "/blog/other", "/reports",
                "/admin", "/accounts", "/assets/app/nothing.js", "/assets/appx/a.js", "/assets/app",
                "/assets/nothing")) {
            HttpResponse<String> response = expect(404, "GET", APP_HOST, path);
            assertThat(response.body()).as(path).contains("NOT_FOUND").doesNotContain("id=\"root\"", "<script");
        }
    }

    /** X-App-Version은 배포 파일에 든 index.html의 해시 앞 12자다. */
    @Test
    void everyResponseCarriesTheVersionOfTheIndexFile() throws Exception {
        String version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(indexBytes()), 0, 6);
        for (HttpResponse<String> response : List.of(
                AppTest.blog(port, "/"), AppTest.blog(port, "/nothing"), AppTest.get(port, "/api/nothing"),
                AppTest.send(port, "GET", APP_HOST, "/posts"), AppTest.send(port, "POST", BLOG_HOST, "/"),
                AppTest.send(port, "GET", "other.test", "/"))) {
            assertThat(response.headers().allValues("X-App-Version")).containsExactly(version);
        }
    }

    @Test
    void blogAddressAcceptsOnlyGetAndHead() throws Exception {
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE")) {
            for (String path : List.of("/", "/posts", "/nothing", "/assets/blog/blog.css")) {
                HttpResponse<String> response = expect(405, method, BLOG_HOST, path);
                if (!method.equals("TRACE")) {
                    assertThat(response.body()).as(method + " " + path).contains("METHOD_NOT_ALLOWED");
                }
            }
        }
    }

    @Test
    void pathOfTheOtherAddressAndUnknownHostAreNotFound() throws Exception {
        expect(404, "GET", BLOG_HOST, "/posts");
        expect(404, "GET", APP_HOST, "/test/blog/boom");
        for (String host : List.of("other.test", "logline.test.evil.test", "www.logline.test", "logline.test.",
                "logline.test:8443", "app.logline.test:80", "127.0.0.1")) {
            HttpResponse<String> response = expect(404, "GET", host, "/");
            assertThat(response.body()).as(host).contains("NOT_FOUND").doesNotContain("타임라인", "<script");
        }
        expect(404, "POST", "other.test", "/");
    }

    @Test
    void hostIsMatchedIgnoringCaseAndDefaultPortAndForwardedHostIsIgnored() throws Exception {
        expect(200, "GET", "LogLine.Test", "/");
        expect(200, "GET", "logline.test:443", "/");
        expect(303, "GET", "APP.LOGLINE.TEST", "/");
        // 전달 헤더로 다른 주소인 척해도 Host만 본다.
        expect(200, "GET", BLOG_HOST, "/", "X-Forwarded-Host", APP_HOST);
        expect(404, "GET", BLOG_HOST, "/posts", "X-Forwarded-Host", APP_HOST);
        expect(404, "GET", "other.test", "/", "X-Forwarded-Host", BLOG_HOST);
        expect(405, "POST", BLOG_HOST, "/", "X-Forwarded-Host", APP_HOST);
        expect(404, "GET", BLOG_HOST, "/posts", "Forwarded", "host=" + APP_HOST);
    }

    @Test
    void staticFilesBelongToOneAddressAndAreCachedByContentHash() throws Exception {
        String blogCss = link(expect(200, "GET", BLOG_HOST, "/").body(), "/assets/blog/blog-[0-9a-f]{32}\\.css");
        String js = link(indexHtml(), "/assets/app/index-[\\w-]{8}\\.js");
        String appCss = link(indexHtml(), "/assets/app/index-[\\w-]{8}\\.css");

        for (Map.Entry<String, String> file : Map.of(blogCss, BLOG_HOST, js, APP_HOST, appCss, APP_HOST).entrySet()) {
            HttpResponse<String> response = AppTest.send(port, "GET", file.getValue(), file.getKey());
            assertThat(response.statusCode()).as(file.getKey()).isEqualTo(200);
            assertThat(response.headers().allValues("Cache-Control")).containsExactly("max-age=31536000");
            assertThat(response.headers().firstValue("X-Content-Type-Options")).contains("nosniff");
        }
        expect(200, "GET", APP_HOST, "/assets/app/licenses.md");
        expect(404, "GET", BLOG_HOST, js);
        expect(404, "GET", BLOG_HOST, appCss);
        expect(404, "GET", BLOG_HOST, "/assets/app/licenses.md");
        expect(404, "GET", APP_HOST, blogCss);
        expect(404, "GET", APP_HOST, "/assets/blog/blog.css");
        // 경로를 돌아가도 다른 주소의 파일은 나오지 않는다.
        expect(404, "GET", APP_HOST, "/assets/app/../blog/blog.css");
    }

    /** 정상, 404, 405, 500, 503에서 헤더가 한 번씩 붙고 블로그 주소에는 스크립트와 쿠키가 없다. */
    @Test
    void everyResponseHasTheHeadersOfItsAddress() throws Exception {
        check(BLOG_HEADERS, expect(200, "GET", BLOG_HOST, "/"));
        check(BLOG_HEADERS, expect(404, "GET", BLOG_HOST, "/nothing"));
        check(BLOG_HEADERS, expect(404, "GET", BLOG_HOST, "/error"));
        check(BLOG_HEADERS, expect(405, "POST", BLOG_HOST, "/"));
        check(BLOG_HEADERS, expect(500, "GET", BLOG_HOST, "/test/blog/boom"));
        check(BLOG_HEADERS, expect(503, "GET", BLOG_HOST, "/test/blog/slow"));
        check(BLOG_HEADERS, expect(404, "GET", "other.test", "/"));

        check(APP_HEADERS, expect(303, "GET", APP_HOST, "/"));
        check(APP_HEADERS, expect(200, "GET", APP_HOST, "/posts"));
        check(APP_HEADERS, expect(404, "GET", APP_HOST, "/nothing"));
        // 토큰 없는 변경 요청은 처리기를 찾기 전에 거부한다. 토큰이 있으면 405다.
        check(APP_HEADERS, expect(403, "POST", APP_HOST, "/posts"));
        HttpResponse<String> notAllowed = new ApiClient(port).write("POST", "/posts", null);
        assertThat(notAllowed.statusCode()).isEqualTo(405);
        check(APP_HEADERS, notAllowed);
        check(APP_HEADERS, expect(500, "GET", APP_HOST, "/test/boom"));
    }

    @Test
    void blogAddressIgnoresCookiesAndNeverSetsOne() throws Exception {
        HttpResponse<String> response = expect(200, "GET", BLOG_HOST, "/test/blog/request",
                "Cookie", "__Host-SESSION=abc; SESSION=def; JSESSIONID=ghi");

        assertThat(response.body())
                .isEqualTo("cookies=0 session=false sessionId=null header=null headers=false named=false");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
    }

    private static byte[] indexBytes() throws IOException {
        try (InputStream in = SiteRoutingTest.class.getResourceAsStream("/app/index.html")) {
            return in.readAllBytes();
        }
    }

    private static String indexHtml() throws IOException {
        return new String(indexBytes(), StandardCharsets.UTF_8);
    }

    private HttpResponse<String> expect(int status, String method, String host, String path, String... headers)
            throws Exception {
        HttpResponse<String> response = AppTest.send(port, method, host, path, headers);
        assertThat(response.statusCode()).as(method + " " + host + path).isEqualTo(status);
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        return response;
    }

    private static void check(Map<String, String> expected, HttpResponse<String> response) {
        expected.forEach((name, value) -> assertThat(response.headers().allValues(name))
                .as(response.statusCode() + " " + response.uri().getPath() + " " + name)
                .containsExactly(value));
        if (expected == BLOG_HEADERS) {
            assertThat(response.body()).doesNotContain("<script");
        }
    }

    private static String link(String body, String pattern) {
        Matcher matcher = Pattern.compile(pattern).matcher(body);
        assertThat(matcher.find()).as(pattern + " in " + body).isTrue();
        return matcher.group();
    }
}
