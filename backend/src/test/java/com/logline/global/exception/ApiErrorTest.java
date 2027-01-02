package com.logline.global.exception;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.AppTest;
import jakarta.servlet.Filter;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.ProbeControllers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** /api/의 오류는 어디에서 거부되든 설계 3.1의 JSON이다. 예시 파일(contract/)은 React 시험도 읽는다. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ProbeControllers.class, ApiErrorTest.BrokenFilter.class})
public class ApiErrorTest {

    /** 처리기에 닿기 전에 필터가 거부하거나 실패하는 경우 */
    @TestConfiguration(proxyBeanMethods = false)
    public static class BrokenFilter {

        @Bean
        FilterRegistrationBean<Filter> brokenFilter() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                throw new IllegalStateException("connect failed: " + ProbeControllers.SECRET);
            });
            registration.addUrlPatterns("/api/test/filter");
            return registration;
        }
    }

    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    @AfterAll
    public static void stopDatabase() {
        POSTGRES.stop();
    }

    @DynamicPropertySource
    public static void properties(DynamicPropertyRegistry registry) {
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            String[] pair = setting.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @LocalServerPort
    public int port;

    @Test
    public void unknownAddressIsNotFoundForEveryMethod() throws Exception {
        for (String method : new String[] {"GET", "POST", "PUT", "DELETE"}) {
            matchesContract(404, method.equals("GET")
                    ? new ApiClient(port).get("/api/nothing")
                    : new ApiClient(port).write(method, "/api/nothing", null));
        }
    }

    @Test
    public void unsupportedMethodNamesTheAllowedOnes() throws Exception {
        HttpResponse<String> response = new ApiClient(port).write("DELETE", "/api/test/boom", null);

        matchesContract(405, response);
        assertThat(response.headers().firstValue("Allow").orElseThrow()).contains("GET");
    }

    @Test
    public void unreadableRequestsAreInvalidInput() throws Exception {
        matchesContract(422, post("application/json", "{\"title\":"));
        matchesContract(422, post("application/json", ""));
        matchesContract(422, post("text/plain", "title"));
        matchesContract(422, AppTest.get(port, "/api/test/number?n=many"));
        matchesContract(422, AppTest.get(port, "/api/test/number"));
        // 모르는 필드는 무시한다.
        assertThat(post("application/json", "{\"title\":\"t\",\"other\":1}").statusCode()).isEqualTo(200);
    }

    @Test
    public void ruleViolationBecomesItsErrorCodeWithDetails() throws Exception {
        HttpResponse<String> response = AppTest.get(port, "/api/test/rule");

        assertThat(response.statusCode()).isEqualTo(409);
        JsonNode body = JSON.readTree(response.body());
        assertThat(body.get("errorCode").asString()).isEqualTo("EDIT_CONFLICT");
        assertThat(body.get("details").get("latestVersion").asInt()).isEqualTo(7);
    }

    @Test
    public void errorsInsideAndBeforeTheHandlerHideInternals() throws Exception {
        for (String path : new String[] {"/api/test/boom", "/api/test/filter"}) {
            HttpResponse<String> response = AppTest.get(port, path);

            matchesContract(500, response);
            assertThat(response.body()).as(path)
                    .doesNotContain(ProbeControllers.SECRET, "Exception", "com.logline");
        }
    }

    @Test
    public void jsonIsReturnedWhateverTheCallerAccepts() throws Exception {
        matchesContract(404, AppTest.get(port, "/api/nothing", "Accept", "text/xml"));
    }

    @Test
    public void blogAddressAndUnknownHostDoNotOpenTheApi() throws Exception {
        for (String path : new String[] {"/api/test/boom", "/api/test/db", "/api/nothing"}) {
            matchesContract(404, AppTest.blog(port, path));
            matchesContract(404, AppTest.send(port, "GET", "other.test", path));
            matchesContract(405, AppTest.send(port, "POST", BLOG_HOST, path));
        }
    }

    /** 원래 경로만, 또는 정리한 경로만 /api/인 요청도 JSON이다(리뷰 3의 2.1). */
    @Test
    public void encodedAndDottedApiPathsAnswerJson() throws Exception {
        matchesContract(404, AppTest.get(port, "/%61pi/nothing"));
        HttpResponse<String> rule = AppTest.get(port, "/%61pi/test/rule");
        assertThat(rule.statusCode()).isEqualTo(409);
        assertThat(rule.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        // 앱의 404이거나 보안 필터의 거절이다. 어느 쪽이든 JSON이어야 한다.
        assertThat(AppTest.get(port, "/api/../posts").headers().firstValue("Content-Type").orElseThrow())
                .startsWith("application/json");
    }

    private HttpResponse<String> post(String type, String body) throws IOException, InterruptedException {
        ApiClient client = new ApiClient(port);
        return client.send("POST", "/api/test/echo", body, "Content-Type", type,
                "Origin", ApiClient.ORIGIN, "X-CSRF-TOKEN", client.token());
    }

    /** 추적 ID만 이번 값으로 바꾸면 예시와 같아야 한다. */
    public static void matchesContract(int status, HttpResponse<String> response) throws IOException {
        assertThat(response.statusCode()).as(response.uri().getPath()).isEqualTo(status);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        Path file = Path.of(System.getProperty("logline.test.contract"), "errors.json");
        for (JsonNode example : JSON.readTree(Files.readString(file))) {
            if (example.get("status").asInt() == status) {
                ObjectNode expected = (ObjectNode) example.get("body");
                expected.put("traceId", response.headers().firstValue("X-Trace-Id").orElseThrow());
                assertThat(JSON.readTree(response.body())).isEqualTo(expected);
                return;
            }
        }
        throw new AssertionError("예시가 없는 상태: " + status);
    }
}
