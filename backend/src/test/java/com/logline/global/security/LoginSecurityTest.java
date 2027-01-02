package com.logline.global.security;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.AppTest;
import com.logline.FakeProvider;
import com.logline.domain.account.AccountTestBase;
import com.logline.global.exception.ApiErrorTest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** 제공자의 실패(설계 6.5), CSRF와 Origin(설계 1.2의 규칙 6), 블로그 주소. E16. */
class LoginSecurityTest extends AccountTestBase {

    @Test
    void authorizationAsksOnlyForOpenidWithStateAndNonce() throws Exception {
        Started started = start(client(), "kakao");

        assertThat(started.location().getRawQuery())
                .contains("scope=openid&", "client_id=test-id", "response_type=code",
                        "redirect_uri=https://app.logline.test/login/oauth2/code/kakao");
        assertThat(started.state()).isNotBlank();
        assertThat(started.nonce()).isNotBlank();
        assertThat(start(client(), "google").state()).isNotEqualTo(started.state());
        assertThat(client().get("/oauth2/authorization/naver").statusCode()).isEqualTo(404);
        assertThat(client().get("/login/oauth2/code/naver?code=c&state=s").statusCode()).isEqualTo(404);
    }

    @Test
    void googleLoginSignsUpASeparateAccount() throws Exception {
        member("shared-subject", "kakao_one");
        ApiClient client = client();
        Started started = start(client, "google");
        HttpResponse<String> response = callback(client, "google",
                "code=" + PROVIDER.code("shared-subject", started.nonce()) + "&state=" + started.state());

        assertThat(response.headers().firstValue("Location")).contains("/signup");
        assertThat(client.session().get("signupProvider").asString()).isEqualTo("GOOGLE");
    }

    @Test
    void cancellingReturnsToTheLoginScreen() throws Exception {
        ApiClient client = client();
        Started started = start(client, "kakao");

        notLoggedIn(client, callback(client, "kakao", "error=access_denied&state=" + started.state()),
                "/login?error=CANCELLED");
    }

    @Test
    void providerFailuresCreateNeitherAccountNorLogin() throws Exception {
        Map<String, Function<Started, FakeProvider.Answer>> broken = Map.of(
                "서명", s -> ok(PROVIDER.sign(PROVIDER.claims("x", s.nonce()).build(), true)),
                "대상", s -> ok(PROVIDER.sign(PROVIDER.claims("x", s.nonce())
                        .audience(List.of("another-app")).build(), false)),
                "nonce", s -> ok(PROVIDER.sign(PROVIDER.claims("x", "another-nonce").build(), false)),
                "만료", s -> ok(PROVIDER.sign(PROVIDER.claims("x", s.nonce())
                        .expirationTime(Date.from(Instant.now().minusSeconds(120)))
                        .issueTime(Date.from(Instant.now().minusSeconds(600))).build(), false)),
                "발급자", s -> ok(PROVIDER.sign(PROVIDER.claims("x", s.nonce())
                        .issuer("https://evil.example").build(), false)),
                "긴 식별자", s -> ok(PROVIDER.sign(PROVIDER.claims("x".repeat(256), s.nonce()).build(), false)),
                "5xx", s -> new FakeProvider.Answer(503, 0, ""),
                "응답 지연", s -> new FakeProvider.Answer(200, 7_000,
                        PROVIDER.sign(PROVIDER.claims("x", s.nonce()).build(), false)));

        for (var scenario : broken.entrySet()) {
            ApiClient client = client();
            Started started = start(client, "kakao");
            String code = PROVIDER.code(scenario.getValue().apply(started));
            long before = System.nanoTime();
            HttpResponse<String> response = callback(client, "kakao", "code=" + code + "&state=" + started.state());
            long millis = (System.nanoTime() - before) / 1_000_000;

            assertThat(response.headers().firstValue("Location")).as(scenario.getKey())
                    .contains("/login?error=LOGIN_FAILED");
            notLoggedIn(client, response, "/login?error=LOGIN_FAILED");
            if (scenario.getKey().equals("응답 지연")) {
                System.out.println("응답 지연 뒤 실패까지 " + millis + "ms");
                assertThat(millis).isBetween(4_500L, 6_800L);
            }
        }
    }

    @Test
    void stateMustMatchTheStartedLogin() throws Exception {
        ApiClient client = client();
        Started started = start(client, "kakao");
        notLoggedIn(client, callback(client, "kakao",
                "code=" + PROVIDER.code("x", started.nonce()) + "&state=forged"), "/login?error=LOGIN_FAILED");
        // 시작하지 않은 세션에는 받아들일 것이 없다.
        ApiClient other = client();
        notLoggedIn(other, callback(other, "kakao",
                "code=" + PROVIDER.code("x", started.nonce()) + "&state=" + started.state()),
                "/login?error=LOGIN_FAILED");
    }

    private static FakeProvider.Answer ok(String idToken) {
        return new FakeProvider.Answer(200, 0, idToken);
    }

    private void notLoggedIn(ApiClient client, HttpResponse<String> response, String location) throws Exception {
        assertThat(response.statusCode()).isEqualTo(303);
        assertThat(response.headers().firstValue("Location")).contains(location);
        assertThat(client.session().get("state").asString()).isEqualTo("ANONYMOUS");
        assertThat(count("users")).isZero();
    }

    /** 토큰과 Origin을 모두 검사한다. 거부한 요청은 아무것도 바꾸지 않는다. */
    @Test
    void changesNeedTheSessionTokenAndTheAppOrigin() throws Exception {
        ApiClient client = member("subject-1", "csrf");
        String token = client.token();
        String otherToken = client().token();
        String change = "{\"name\":\"바뀜\",\"intro\":\"\",\"theme\":\"NIGHT\"}";
        String origin = ApiClient.ORIGIN;

        for (String path : new String[] {"/api/blog", "/%61pi/blog", "/api/%62log"}) {
            refused(client.send("PUT", path, change, "Content-Type", "application/json"));
            refused(client.send("PUT", path, change, "Origin", origin, "Content-Type", "application/json"));
            refused(client.send("PUT", path, change, "Origin", origin, "X-CSRF-TOKEN", otherToken,
                    "Content-Type", "application/json"));
            refused(client.send("PUT", path, change, "X-CSRF-TOKEN", token, "Content-Type", "application/json"));
            for (String wrong : new String[] {"null", "https://" + BLOG_HOST, "http://" + APP_HOST,
                    origin + ".evil.test", "https://evil.test"}) {
                refused(client.send("PUT", path, change, "Origin", wrong, "X-CSRF-TOKEN", token,
                        "Content-Type", "application/json"));
            }
        }
        // 토큰은 헤더로만 받는다.
        refused(client.send("PUT", "/api/blog?_csrf=" + token, change, "Origin", origin,
                "Content-Type", "application/json"));
        refused(client.send("DELETE", "/api/session", null));
        refused(client.send("POST", "/api/signup", signupBody("n", "other"), "Content-Type", "application/json"));

        assertThat(db.sql("SELECT name || '|' || theme FROM blogs").query(String.class).single())
                .isEqualTo("닉네임의 블로그|BASIC");
        assertThat(client.session().get("state").asString()).isEqualTo("MEMBER");
        // 같은 값이 토큰과 Origin을 갖추면 받아들인다.
        assertThat(client.send("PUT", "/api/blog", change, "Origin", origin, "X-CSRF-TOKEN", token,
                "Content-Type", "application/json").statusCode()).isEqualTo(200);
    }

    private static void refused(HttpResponse<String> response) throws Exception {
        ApiErrorTest.matchesContract(403, response);
    }

    /** E16: 로그인 없는 요청, 없는 주소, 깨진 JSON. */
    @Test
    void apiErrorsAreJson() throws Exception {
        ApiClient anonymous = client();
        ApiErrorTest.matchesContract(401, anonymous.get("/api/account"));
        ApiErrorTest.matchesContract(401, anonymous.get("/api/blog"));
        ApiErrorTest.matchesContract(401, anonymous.write("PUT", "/api/blog", "{}"));
        ApiErrorTest.matchesContract(404, anonymous.get("/api/nothing"));

        ApiClient client = member("subject-1", "errors");
        ApiErrorTest.matchesContract(404, client.write("POST", "/api/nothing", "{}"));
        ApiErrorTest.matchesContract(422, client.write("PUT", "/api/blog", "{"));
    }

    @Test
    void blogAddressNeverReadsOrSetsCookies() throws Exception {
        ApiClient client = member("subject-1", "reader");
        String cookie = "__Host-SESSION=" + client.cookie();

        for (String[] request : new String[][] {
                {"GET", "/"}, {"GET", "/terms"}, {"GET", "/privacy"}, {"GET", "/api/session"},
                {"GET", "/api/account"}, {"GET", "/oauth2/authorization/kakao"},
                {"GET", "/login/oauth2/code/kakao?code=c&state=s"}, {"GET", "/login"}, {"GET", "/dev/login"},
                {"POST", "/api/signup"}, {"PUT", "/api/blog"}, {"DELETE", "/api/session"}, {"TRACE", "/"},
                {"GET", "/a;b"}, {"GET", "//"}}) {
            HttpResponse<String> response = AppTest.send(port, request[0], BLOG_HOST, request[1], "Cookie", cookie);

            assertThat(response.statusCode()).as(request[0] + " " + request[1]).isLessThan(500);
            assertThat(response.headers().allValues("Set-Cookie")).as(request[0] + " " + request[1]).isEmpty();
        }
        assertThat(AppTest.blog(port, "/terms").body()).contains("초안", "2027-01-01-draft");
        assertThat(AppTest.blog(port, "/privacy").body()).contains("초안", "2027-01-01-draft", "해시값");
        assertThat(client().get("/terms").statusCode()).isEqualTo(404);
        assertThat(client.session().get("state").asString()).isEqualTo("MEMBER");
    }

    /** 화면 경로의 오류 화면은 확장자와 상관없이 HTML이다(리뷰 3의 2.3). */
    @Test
    void errorScreensAreAlwaysHtml() throws Exception {
        for (String host : new String[] {APP_HOST, BLOG_HOST}) {
            String path = host.equals(APP_HOST) ? "/assets/app/nothing.js" : "/assets/blog/nothing.css";
            HttpResponse<String> response = AppTest.send(port, "GET", host, path);

            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Type")).contains("text/html;charset=UTF-8");
        }
    }
}
