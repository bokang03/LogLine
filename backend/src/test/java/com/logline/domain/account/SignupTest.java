package com.logline.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.FakeProvider;
import com.logline.global.exception.ApiErrorTest;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 로그인, 가입, 계정, 블로그 설정(설계 3.3, 3.4). N1, N10, E12, E27, C8. */
@ExtendWith(OutputCaptureExtension.class)
class SignupTest extends AccountTestBase {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void firstLoginSignsUpAndTheNextLoginOpensMyPosts() throws Exception {
        ApiClient client = client();
        JsonNode anonymous = client.session();
        matches("session.json", "anonymous", anonymous, "csrfToken");

        assertThat(login(client, "subject-1")).isEqualTo("/signup");
        JsonNode signingUp = client.session();
        matches("session.json", "signup", signingUp, "csrfToken");
        assertThat(count("users")).isZero();

        HttpResponse<String> created = client.write("POST", "/api/signup", signupBody("홍길동", "hong_1"));
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        matches("session.json", "member", ApiClient.json(created), "csrfToken");

        // N1: 사용자, 동의 3건, 블로그가 함께 저장된다.
        assertThat(count("users")).isOne();
        assertThat(db.sql("SELECT type || ' ' || document_version FROM consents ORDER BY id")
                .query(String.class).list())
                .containsExactly("TERMS 2027-01-01-draft", "PRIVACY 2027-01-01-draft", "AGE_14 2027-01-01-draft");
        assertThat(db.sql("SELECT handle || '|' || name || '|' || theme FROM blogs").query(String.class).single())
                .isEqualTo("hong_1|홍길동의 블로그|BASIC");

        HttpResponse<String> account = client.get("/api/account");
        assertThat(account.statusCode()).isEqualTo(200);
        ObjectNode body = (ObjectNode) ApiClient.json(account);
        body.get("consents").forEach(consent -> ((ObjectNode) consent).put("agreedAt", "*"));
        matches("account.json", null, body, "joinedAt");

        matches("blog.json", null, ApiClient.json(client.get("/api/blog")));

        // N10: 저장한 테마가 다음 조회부터 반영된다.
        HttpResponse<String> changed = client.write("PUT", "/api/blog",
                "{\"name\":\"기록\",\"intro\":\"첫 줄\\n둘째 줄\",\"theme\":\"NIGHT\"}");
        assertThat(changed.statusCode()).as(changed.body()).isEqualTo(200);
        JsonNode blog = ApiClient.json(client.get("/api/blog"));
        assertThat(blog.get("theme").asString()).isEqualTo("NIGHT");
        assertThat(blog.get("intro").asString()).isEqualTo("첫 줄\n둘째 줄");

        assertThat(client.write("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
        assertThat(client.session().get("state").asString()).isEqualTo("ANONYMOUS");
        assertThat(client.get("/api/account").statusCode()).isEqualTo(401);
        assertThat(login(client, "subject-1")).isEqualTo("/posts");
        assertThat(client.session().get("state").asString()).isEqualTo("MEMBER");
        // 로그인하지 않았어도 로그아웃은 같다.
        assertThat(client().write("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
    }

    @Test
    void onlyTheConfiguredAccountIsAnOperator() throws Exception {
        ApiClient operator = member("admin-subject", "operator");
        ApiClient other = member("someone", "someone");

        assertThat(operator.session().get("member").get("admin").asBoolean()).isTrue();
        assertThat(other.session().get("member").get("admin").asBoolean()).isFalse();
    }

    @Test
    void sessionIdAndTokenChangeOnLoginAndSignup() throws Exception {
        ApiClient client = client();
        String anonymousToken = client.token();
        String anonymousCookie = client.cookie();

        login(client, "subject-1");
        String signupCookie = client.cookie();
        String signupToken = client.token();
        assertThat(signupCookie).isNotEqualTo(anonymousCookie);
        assertThat(signupToken).isNotEqualTo(anonymousToken);

        client.write("POST", "/api/signup", signupBody("닉네임", "fixation"));
        assertThat(client.cookie()).isNotEqualTo(signupCookie);

        // 로그인 전의 세션 번호로는 로그인 뒤의 정보를 볼 수 없다.
        for (String stolen : new String[] {anonymousCookie, signupCookie}) {
            ApiClient attacker = client();
            attacker.cookie(stolen);
            assertThat(attacker.get("/api/account").statusCode()).isEqualTo(401);
            attacker.cookie(stolen);
            assertThat(attacker.session().get("state").asString()).isEqualTo("ANONYMOUS");
        }
        assertThat(client.get("/api/account").statusCode()).isEqualTo(200);
    }

    @Test
    void membersKeepTheSessionTwelveHoursAndOthersThirtyMinutes() throws Exception {
        ApiClient client = client();
        client.token();
        assertThat(interval(client)).isEqualTo(30 * 60);
        login(client, "subject-1");
        assertThat(interval(client)).isEqualTo(30 * 60);
        client.write("POST", "/api/signup", signupBody("닉네임", "interval"));
        assertThat(interval(client)).isEqualTo(12 * 60 * 60);

        ApiClient again = client();
        login(again, "subject-1");
        assertThat(interval(again)).isEqualTo(12 * 60 * 60);
    }

    private static int interval(ApiClient client) {
        return SESSIONS.stream()
                .filter(session -> session.getId().equals(client.cookie()))
                .findFirst().orElseThrow()
                .getMaxInactiveInterval();
    }

    @Test
    void invalidSignupNamesEveryFieldAndSavesNothing() throws Exception {
        ApiClient client = client();
        login(client, "subject-1");

        HttpResponse<String> response = client.write("POST", "/api/signup",
                "{\"nickname\":\" \",\"handle\":\"Ab\",\"blogName\":\"" + "가".repeat(51) + "\"}");
        assertThat(response.statusCode()).isEqualTo(422);
        ObjectNode body = (ObjectNode) ApiClient.json(response);
        matches("invalid.json", null, body, "traceId");

        // NUL은 DB가 받지 않는다. 500이 아니라 422여야 한다.
        fails(client, signupBody("a\\u0000b", "handle1"), 422, "INVALID_INPUT");
        fails(client, signupBody("가".repeat(21), "handle1"), 422, "INVALID_INPUT");
        fails(client, signupBody("닉네임", "bad-handle"), 422, "INVALID_INPUT");
        fails(client, signupBody("닉네임", "a".repeat(21)), 422, "INVALID_INPUT");
        fails(client, "{\"nickname\":\"n\",\"handle\":\"handle1\",\"terms\":true,\"privacy\":true}",
                422, "CONSENT_REQUIRED");
        fails(client, "{\"nickname\":\"n\",\"handle\":\"handle1\",\"terms\":true,\"privacy\":false,\"age14\":true}",
                422, "CONSENT_REQUIRED");
        fails(client, "{\"nickname\":", 422, "INVALID_INPUT");
        fails(client, "null", 422, "INVALID_INPUT");
        assertThat(count("users")).isZero();
        // 20자의 닉네임과 이모지는 코드 포인트로 센다.
        assertThat(client.write("POST", "/api/signup", signupBody("😀".repeat(20), "emoji")).statusCode())
                .isEqualTo(201);
    }

    /** E12: 서비스가 쓰는 주소, 쓰는 주소, 탈퇴한 주소. */
    @Test
    void reservedTakenAndRetiredAddressesAreRefused() throws Exception {
        member("owner", "taken");
        retire("gone");
        ApiClient client = client();
        login(client, "subject-2");

        fails(client, signupBody("닉네임", "admin"), 422, "HANDLE_RESERVED");
        fails(client, signupBody("닉네임", "taken"), 409, "HANDLE_TAKEN");
        fails(client, signupBody("닉네임", "gone"), 409, "HANDLE_TAKEN");
        assertThat(count("users")).isOne();
        assertThat(count("consents")).isEqualTo(3);
        assertThat(count("blogs")).isOne();
    }

    @Test
    void signupNeedsALoginAndHappensOnce() throws Exception {
        fails(client(), signupBody("닉네임", "nobody"), 401, "LOGIN_REQUIRED");
        ApiClient member = member("subject-1", "first");
        fails(member, signupBody("닉네임", "second"), 409, "ALREADY_MEMBER");

        // 두 창에서 로그인한 뒤 한쪽에서 가입하면 다른 쪽은 이미 가입한 것이다.
        ApiClient one = client();
        ApiClient two = client();
        login(one, "subject-2");
        login(two, "subject-2");
        assertThat(one.write("POST", "/api/signup", signupBody("닉네임", "third")).statusCode()).isEqualTo(201);
        fails(two, signupBody("닉네임", "fourth"), 409, "ALREADY_MEMBER");
        assertThat(count("blogs")).isEqualTo(2);
    }

    @Test
    void developmentLoginDoesNotExistHere() throws Exception {
        assertThat(client().get("/dev/login").statusCode()).isEqualTo(404);
    }

    /** C8: 같은 주소로 20명이 동시에 가입한다. */
    @Test
    void oneOfTwentyConcurrentSignupsGetsTheAddress() throws Exception {
        List<ApiClient> clients = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ApiClient client = client();
            login(client, "racer-" + i);
            clients.add(client);
        }
        List<HttpResponse<String>> responses = together(clients, signupBody("닉네임", "wanted"));

        Map<String, Long> results = responses.stream()
                .map(response -> response.statusCode() == 201 ? "201"
                        : response.statusCode() + " " + ApiClient.json(response).get("errorCode").asString())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        System.out.println("C8 결과: " + results);
        assertThat(results).containsExactlyInAnyOrderEntriesOf(Map.of("201", 1L, "409 HANDLE_TAKEN", 19L));
        assertThat(count("users")).isOne();
        assertThat(count("consents")).isEqualTo(3);
        assertThat(count("blogs")).isOne();
    }

    @Test
    void twentyConcurrentSignupsInOneSessionMakeOneAccount() throws Exception {
        ApiClient client = client();
        login(client, "one-person");
        String token = client.token();
        List<ApiClient> windows = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            windows.add(client.copy());
        }
        List<HttpResponse<String>> responses = together(windows, signupBody("닉네임", "single"), token);

        Map<Integer, Long> results = responses.stream()
                .collect(Collectors.groupingBy(HttpResponse::statusCode, Collectors.counting()));
        System.out.println("한 세션의 동시 가입 20건: " + results);
        assertThat(results.get(201)).isEqualTo(1);
        assertThat(results.keySet()).allMatch(status -> status < 500);
        assertThat(count("users")).isOne();
        assertThat(count("consents")).isEqualTo(3);
        assertThat(count("blogs")).isOne();
    }

    private List<HttpResponse<String>> together(List<ApiClient> clients, String body) throws Exception {
        List<String> tokens = new ArrayList<>();
        for (ApiClient client : clients) {
            tokens.add(client.token());
        }
        return together(clients, body, tokens);
    }

    private List<HttpResponse<String>> together(List<ApiClient> clients, String body, String token)
            throws Exception {
        return together(clients, body, clients.stream().map(client -> token).toList());
    }

    private List<HttpResponse<String>> together(List<ApiClient> clients, String body, List<String> tokens)
            throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(clients.size())) {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < clients.size(); i++) {
                ApiClient client = clients.get(i);
                String token = tokens.get(i);
                futures.add(pool.submit(() -> {
                    go.await();
                    return client.send("POST", "/api/signup", body, "Origin", ApiClient.ORIGIN,
                            "X-CSRF-TOKEN", token, "Content-Type", "application/json");
                }));
            }
            go.countDown();
            List<HttpResponse<String>> responses = new ArrayList<>();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get());
            }
            return responses;
        }
    }

    /** 탈퇴가 주소를 남기고 회원을 지웠지만 커밋하기 전에, 같은 주소로 가입한다. */
    @Test
    void signupOverlappingAWithdrawalCannotReuseTheAddress() throws Exception {
        member("leaving", "reused");
        ApiClient newcomer = client();
        login(newcomer, "newcomer");
        String token = newcomer.token();

        try (Connection withdrawal = connection()) {
            withdrawal.setAutoCommit(false);
            insertRetired(withdrawal, "reused");
            try (Statement delete = withdrawal.createStatement()) {
                delete.executeUpdate("DELETE FROM users WHERE social_id = 'leaving'");
            }
            CompletableFuture<HttpResponse<String>> signup = CompletableFuture.supplyAsync(() -> {
                try {
                    return newcomer.send("POST", "/api/signup", signupBody("닉네임", "reused"),
                            "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", token, "Content-Type", "application/json");
                } catch (IOException | InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            awaitBlockedStatement();
            withdrawal.commit();

            HttpResponse<String> response = signup.get();
            System.out.println("탈퇴와 겹친 가입: " + response.statusCode());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
            assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo("HANDLE_TAKEN");
        }
        assertThat(count("users")).isZero();
        assertThat(count("consents")).isZero();
        assertThat(count("blogs")).isZero();
    }

    private void awaitBlockedStatement() throws InterruptedException {
        for (int i = 0; i < 150; i++) {
            if (db.sql("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")
                    .query(Long.class).single() > 0) {
                return;
            }
            Thread.sleep(10);
        }
        throw new AssertionError("가입이 탈퇴를 기다리지 않았습니다.");
    }

    /** E27: 다른 기기에서 탈퇴하면 다음 요청이 401이다. */
    @Test
    void sessionEndsAtTheNextRequestAfterTheMemberIsGone() throws Exception {
        ApiClient client = member("subject-1", "leaver");
        db.sql("DELETE FROM users").update();

        HttpResponse<String> response = client.get("/api/account");
        ApiErrorTest.matchesContract(401, response);
        assertThat(client.session().get("state").asString()).isEqualTo("ANONYMOUS");
    }

    /** 잠금 대기 2초를 넘으면 200ms 뒤 한 번 다시 하고, 또 실패하면 503 BUSY다. */
    @Test
    void lockedBlogIsRetriedOnceThenBusy() throws Exception {
        ApiClient client = member("subject-1", "locked");
        String change = "{\"name\":\"새 이름\",\"intro\":\"\",\"theme\":\"PAPER\"}";

        try (Connection other = lockBlogs()) {
            long started = System.nanoTime();
            HttpResponse<String> response = client.write("PUT", "/api/blog", change);
            long millis = (System.nanoTime() - started) / 1_000_000;
            System.out.println("계속 잠김: " + response.statusCode() + " " + millis + "ms");
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo("BUSY");
            assertThat(response.headers().firstValue("Retry-After")).contains("2");
            assertThat(millis).isBetween(4_000L, 8_000L);
        }

        try (Connection other = lockBlogs()) {
            CompletableFuture<Void> release = CompletableFuture.runAsync(() -> {
                try {
                    Thread.sleep(2_100);
                    other.rollback();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            long started = System.nanoTime();
            HttpResponse<String> response = client.write("PUT", "/api/blog", change);
            System.out.println("다시 해서 성공: " + response.statusCode() + " "
                    + (System.nanoTime() - started) / 1_000_000 + "ms");
            release.get();
            assertThat(response.statusCode()).isEqualTo(200);
        }
    }

    private Connection lockBlogs() throws Exception {
        Connection other = connection();
        other.setAutoCommit(false);
        try (Statement lock = other.createStatement()) {
            lock.execute("SELECT * FROM blogs FOR UPDATE");
        }
        return other;
    }

    @Test
    void blogSettingsAreValidated() throws Exception {
        ApiClient client = member("subject-1", "settings");
        for (String body : new String[] {
                "{\"name\":\"\",\"intro\":\"\",\"theme\":\"BASIC\"}",
                "{\"name\":\"n\",\"theme\":\"BASIC\"}",
                "{\"name\":\"n\",\"intro\":\"" + "가".repeat(301) + "\",\"theme\":\"BASIC\"}",
                "{\"name\":\"n\",\"intro\":\"\",\"theme\":\"DARK\"}"}) {
            HttpResponse<String> response = client.write("PUT", "/api/blog", body);
            assertThat(response.statusCode()).as(body).isEqualTo(422);
            assertThat(ApiClient.json(response).get("fields")).as(body).hasSize(1);
        }
        assertThat(client.get("/api/session", "Accept", "text/xml").statusCode()).isEqualTo(406);
        ApiErrorTest.matchesContract(406, client.get("/api/account", "Accept", "text/xml"));
    }

    @Test
    void sessionRequestsAreLimitedPerAddress() throws Exception {
        ApiClient client = client();
        for (int i = 0; i < 120; i++) {
            assertThat(client.get("/api/session").statusCode()).as("%d번째", i + 1).isEqualTo(200);
        }
        HttpResponse<String> response = client.get("/api/session", "X-Forwarded-For", "203.0.113.9");

        ApiErrorTest.matchesContract(429, response);
        assertThat(Long.parseLong(response.headers().firstValue("Retry-After").orElseThrow())).isBetween(1L, 60L);
    }

    @Test
    void logsDoNotContainIdentifiersCodesTokensOrNicknames(CapturedOutput output) throws Exception {
        ApiClient client = client();
        List<String> secrets = new ArrayList<>(List.of("SUBJECT-MARK-7", "닉네임표식"));
        Started started = start(client, "kakao");
        secrets.add(started.state());
        secrets.add(started.nonce());
        secrets.add(client.cookie());
        String idToken = PROVIDER.sign(PROVIDER.claims("SUBJECT-MARK-7", started.nonce()).build(), false);
        String code = PROVIDER.code(new FakeProvider.Answer(200, 0, idToken));
        secrets.add(code);
        secrets.add(idToken);
        callback(client, "kakao", "code=" + code + "&state=" + started.state());
        secrets.add(client.cookie());
        secrets.add(client.token());
        client.write("POST", "/api/signup", signupBody("닉네임표식", "logged"));
        secrets.add(client.cookie());

        // 실패와 거절도 남기지 않는다.
        client.write("POST", "/api/signup", signupBody("닉네임표식", "logged"));
        ApiClient failing = client();
        Started again = start(failing, "kakao");
        secrets.add("WRONG-CODE-MARK");
        callback(failing, "kakao", "code=WRONG-CODE-MARK&state=" + again.state());
        db.sql("DELETE FROM users").update();
        client.get("/api/account");

        assertThat(output.getAll()).contains("login_failed");
        assertThat(output.getAll()).doesNotContain(secrets);
    }

    private static void fails(ApiClient client, String body, int status, String errorCode) throws Exception {
        HttpResponse<String> response = client.write("POST", "/api/signup", body);
        assertThat(response.statusCode()).as(body + " " + response.body()).isEqualTo(status);
        assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo(errorCode);
    }

    private void retire(String handle) throws Exception {
        try (Connection connection = connection()) {
            insertRetired(connection, handle);
        }
    }

    private static void insertRetired(Connection connection, String handle) throws Exception {
        try (PreparedStatement insert =
                connection.prepareStatement("INSERT INTO retired_handles (handle_hash) VALUES (?)")) {
            insert.setBytes(1, MessageDigest.getInstance("SHA-256")
                    .digest(handle.getBytes(StandardCharsets.UTF_8)));
            insert.executeUpdate();
        }
    }

    /** 예시 파일(contract/)은 React 시험도 읽는다. 매번 달라지는 필드는 빼고 비교한다. */
    private static void matches(String file, String name, JsonNode actual, String... varying) throws IOException {
        JsonNode example = JSON.readTree(Files.readString(
                Path.of(System.getProperty("logline.test.contract"), file)));
        ObjectNode expected = (ObjectNode) (name == null ? example : example.get(name));
        ObjectNode copy = (ObjectNode) actual.deepCopy();
        for (String field : varying) {
            assertThat(copy.get(field).asString()).as(field).isNotBlank();
            copy.remove(field);
            expected.remove(field);
        }
        assertThat(copy).isEqualTo(expected);
    }
}
