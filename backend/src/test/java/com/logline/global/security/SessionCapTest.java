package com.logline.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.domain.account.AccountTestBase;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;

/** 살아 있는 세션의 상한(설계 6장). 운영의 50,000개 대신 작은 값으로 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "logline.max-sessions=5")
class SessionCapTest extends AccountTestBase {

    @Test
    void atTheLimitNewSessionsAreRefusedAndExistingOnesKeepWorking(CapturedOutput output) throws Exception {
        ApiClient member = member("subject-1", "first");
        ApiClient leaving = member("subject-2", "second");
        int made = SESSIONS.size();
        for (; made < 5; made++) {
            assertThat(client().get("/api/session").statusCode()).isEqualTo(200);
        }

        ApiClient late = client();
        for (int i = 0; i < 3; i++) {
            HttpResponse<String> refused = late.get("/api/session");
            assertThat(refused.statusCode()).as(refused.body()).isEqualTo(503);
            assertThat(refused.headers().firstValue("Retry-After")).contains("30");
            assertThat(ApiClient.json(refused).get("errorCode").asString()).isEqualTo("SERVICE_UNAVAILABLE");
            HttpResponse<String> login = late.get("/oauth2/authorization/kakao");
            assertThat(login.statusCode()).isEqualTo(303);
            assertThat(login.headers().firstValue("Location")).contains("/login?error=LOGIN_FAILED");
        }
        assertThat(SESSIONS).hasSize(5);
        assertThat(output.getAll().lines().filter(line -> line.contains("\"alert\":true"))).hasSize(1);

        assertThat(member.session().get("state").asString()).isEqualTo("MEMBER");
        assertThat(member.write("PUT", "/api/blog", "{\"name\":\"n\",\"intro\":\"\",\"theme\":\"NIGHT\"}")
                .statusCode()).isEqualTo(200);

        assertThat(leaving.write("DELETE", "/api/session", null).statusCode()).isEqualTo(204);
        assertThat(late.get("/api/session").statusCode()).isEqualTo(200);
    }
}
