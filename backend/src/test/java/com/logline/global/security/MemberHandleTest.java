package com.logline.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.AppTest;
import com.logline.domain.account.AccountTestBase;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 회원에게 답하는 모든 /api/ 응답에 그 회원의 주소가 있다(설계 4.6). */
class MemberHandleTest extends AccountTestBase {

    @Test
    void everyApiAnswerToAMemberNamesThemIncludingErrors() throws Exception {
        ApiClient client = client();
        login(client, "subject-1");
        assertThat(handle(client.get("/api/session"))).isEmpty();
        // 가입의 응답부터 붙는다.
        assertThat(handle(client.write("POST", "/api/signup", signupBody("n", "first")))).containsExactly("first");

        String change = "{\"name\":\"n\",\"intro\":\"\",\"theme\":\"NIGHT\"}";
        assertNamed(client.get("/api/session"), 200);
        assertNamed(client.get("/api/blog"), 200);
        assertNamed(client.write("PUT", "/api/blog", "{"), 422);
        assertNamed(client.get("/api/nothing"), 404);
        assertNamed(client.get("/api/blog", "Accept", "text/plain"), 406);
        // 필터에서 거절한 응답도 같다.
        assertNamed(client.send("PUT", "/api/blog", change, "Content-Type", "application/json"), 403);
        assertNamed(client.send("PUT", "/api/blog", change, "Origin", ApiClient.ORIGIN,
                "X-CSRF-TOKEN", "wrong", "Content-Type", "application/json"), 403);
        assertNamed(client.write("DELETE", "/api/session", null), 204);

        assertThat(handle(client.get("/api/blog"))).isEmpty();
        assertThat(handle(client().get("/api/session"))).isEmpty();
        assertThat(handle(AppTest.blog(port, "/api/blog"))).isEmpty();
    }

    @Test
    void theNextLoginNamesTheAccountOfThatSession() throws Exception {
        member("subject-a", "account_a");
        member("subject-b", "account_b");
        ApiClient client = client();
        login(client, "subject-a");
        assertNamed(client.get("/api/blog"), 200, "account_a");
        login(client, "subject-b");
        assertNamed(client.get("/api/blog"), 200, "account_b");
    }

    private static List<String> handle(HttpResponse<String> response) {
        return response.headers().allValues("X-Member-Handle");
    }

    private static void assertNamed(HttpResponse<String> response, int status) {
        assertNamed(response, status, "first");
    }

    private static void assertNamed(HttpResponse<String> response, int status, String name) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(handle(response)).as(response.request().method() + " " + response.uri()).containsExactly(name);
    }
}
