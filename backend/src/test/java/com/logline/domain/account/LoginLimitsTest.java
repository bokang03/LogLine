package com.logline.domain.account;

import static com.logline.AppTest.APP_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.FakeProvider;
import com.logline.global.exception.ApiErrorTest;
import com.logline.global.security.AccessRules;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 로그인 시작의 제한, 운영자 알림의 기준, ID 토큰의 sub(설계 6장). */
@ExtendWith(OutputCaptureExtension.class)
class LoginLimitsTest extends AccountTestBase {

    @Autowired
    RequestMappingHandlerMapping requestMappingHandlerMapping;

    @Test
    void twoThousandLoginStartsMakeAtMostThirtySessions() throws Exception {
        int before = SESSIONS.size();
        HttpResponse<String> last = null;
        int redirected = 0;
        for (int i = 0; i < 2_000; i++) {
            last = client().get("/oauth2/authorization/" + (i % 2 == 0 ? "kakao" : "google"));
            if (last.statusCode() == 302) {
                redirected++;
            }
        }
        int made = SESSIONS.size() - before;
        System.out.println("로그인 시작 2000회: 만든 세션 " + made + ", 302 " + redirected);

        assertThat(made).isLessThanOrEqualTo(30);
        assertThat(last.statusCode()).isEqualTo(303);
        assertThat(last.headers().firstValue("Location")).contains("/login?error=LOGIN_FAILED");
        assertThat(last.headers().allValues("Set-Cookie")).isEmpty();
        // 세션 조회의 횟수는 따로 센다.
        assertThat(client().get("/api/session").statusCode()).isEqualTo(200);
    }

    /** 토큰은 세션에 있으므로 세션 없는 변경 요청은 거절만 하면 된다. 거절하려고 세션을 만들지 않는다. */
    @Test
    void changesWithoutASessionDoNotMakeOne() throws Exception {
        int before = SESSIONS.size();
        for (int i = 0; i < 50; i++) {
            ApiErrorTest.matchesContract(403, client().send("PUT", "/api/blog", "{}",
                    "Origin", "https://" + APP_HOST, "Content-Type", "application/json"));
        }
        System.out.println("세션 없는 변경 요청 50회: 만든 세션 " + (SESSIONS.size() - before));

        assertThat(SESSIONS.size()).isEqualTo(before);
    }

    @Test
    void onlyProviderFailuresAlertAndAtMostOncePerFiveMinutes(CapturedOutput output) throws Exception {
        for (int i = 0; i < 10; i++) {
            ApiClient client = client();
            // 시작 기록이 없는 콜백, 틀린 state, 틀린 인가 코드는 누구나 만들 수 있다.
            callback(client, "kakao", "code=x&state=y" + i);
            Started started = start(client, "kakao");
            callback(client, "kakao", "code=x&state=wrong" + i);
            Started again = start(client, "kakao");
            callback(client, "kakao", "code=unknown&state=" + again.state());
            assertThat(started.state()).isNotEqualTo(again.state());
        }
        assertThat(alerts(output)).as("엉터리 콜백 30회").isZero();

        CLOCK_OFFSET.addAndGet(120_000);
        failWithServerError(10);
        assertThat(alerts(output)).as("5xx 10회").isEqualTo(1);
        CLOCK_OFFSET.addAndGet(120_000);
        failWithServerError(10);
        assertThat(alerts(output)).as("5분 안의 10회 더").isEqualTo(1);
    }

    private void failWithServerError(int times) throws Exception {
        for (int i = 0; i < times; i++) {
            ApiClient client = client();
            Started started = start(client, "kakao");
            String code = PROVIDER.code(new FakeProvider.Answer(503, 0, ""));
            callback(client, "kakao", "code=" + code + "&state=" + started.state());
        }
    }

    private static long alerts(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains("\"alert\":true")).count();
    }

    @Test
    void lockConflictIsAnsweredWithoutAnAlert(CapturedOutput output) throws Exception {
        ApiClient client = member("subject-1", "locked");
        long before = alerts(output);
        try (Connection other = connection()) {
            other.setAutoCommit(false);
            other.createStatement().execute("SELECT id FROM blogs FOR UPDATE");

            HttpResponse<String> response = client.write("PUT", "/api/blog",
                    "{\"name\":\"n\",\"intro\":\"\",\"theme\":\"NIGHT\"}");

            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(ApiClient.json(response).get("errorCode").asString()).isEqualTo("BUSY");
            other.rollback();
        }
        assertThat(alerts(output)).isEqualTo(before);
        assertThat(output.getAll()).contains("db_lock_conflict");
    }

    @Test
    void blankSubjectIsAFailedLoginNotAServerError() throws Exception {
        for (String subject : new String[] {"", "   "}) {
            ApiClient client = client();
            Started started = start(client, "kakao");

            HttpResponse<String> response = callback(client, "kakao",
                    "code=" + PROVIDER.code(subject, started.nonce()) + "&state=" + started.state());

            assertThat(response.statusCode()).as("sub=[" + subject + "]").isEqualTo(303);
            assertThat(response.headers().firstValue("Location")).contains("/login?error=LOGIN_FAILED");
            assertThat(client.session().get("state").asString()).isEqualTo("ANONYMOUS");
        }
        assertThat(count("users")).isZero();
    }

    /** 권한을 적지 않으면 회원 전용이라는 규칙은 /api/에만 걸린다. 그 밖에 붙이면 아무 효과가 없다. */
    @Test
    void accessAnnotationIsOnlyUsedUnderApi() {
        Set<String> outside = AccessRules.handlersOutsideApi(requestMappingHandlerMapping);

        assertThat(outside).isEmpty();
    }
}
