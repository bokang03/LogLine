package com.logline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.ProbeControllers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 첫 화면, 오류 화면, 추적 ID, 로그, Flyway V1과 핵심 제약, DB 연결 설정. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ProbeControllers.class)
@ExtendWith(OutputCaptureExtension.class)
class WebAndSchemaTest {

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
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
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Test
    void firstPageOpensWithTraceId() throws Exception {
        HttpResponse<String> response = AppTest.blog(port, "/");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("LogLine").doesNotContain("<script");
        assertThat(response.headers().firstValue("X-Trace-Id")).isPresent();
    }

    @Test
    void unexpectedErrorHidesInternalsAndSharesOneTraceId(CapturedOutput output) throws Exception {
        HttpResponse<String> response = AppTest.get(port, "/test/boom");

        String traceId = response.headers().firstValue("X-Trace-Id").orElseThrow();
        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.body())
                .contains("INTERNAL_ERROR", traceId)
                .doesNotContain(ProbeControllers.SECRET, "10.1.2.3", "jdbc:", "Exception", "\tat ", "com.logline");

        JsonNode log = jsonLine(output, traceId);
        assertThat(log.get("level").asString()).isEqualTo("ERROR");
        assertThat(log.get("errorCode").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(log.get("event").asString()).isEqualTo("unexpected_error");
        assertThat(log.get("alert").asBoolean()).isTrue();
        assertThat(log.has("elapsedMs")).isTrue();
        assertThat(log.get("stack_trace").asString()).contains("IllegalStateException");
    }

    @Test
    void constraintViolationDoesNotLogTheValue(CapturedOutput output) throws Exception {
        for (String path : List.of("/test/duplicate", "/test/duplicate-batch")) {
            HttpResponse<String> response = AppTest.get(port, path);

            assertThat(response.statusCode()).isEqualTo(500);
            assertThat(response.body()).doesNotContain("SOCIAL-ID-MARK");
            JsonNode log = jsonLine(output, response.headers().firstValue("X-Trace-Id").orElseThrow());
            assertThat(log.get("stack_trace").asString()).contains("users_social_provider_social_id_key");
        }
        assertThat(output.getAll()).doesNotContain("SOCIAL-ID-MARK");
    }

    @Test
    void connectionLostBeforeCommitAsksToCheckAgain(CapturedOutput output) throws Exception {
        HttpResponse<String> response = AppTest.get(port, "/test/commit-lost");

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.headers().firstValue("Retry-After")).contains("30");
        assertThat(response.body()).contains("SERVICE_UNAVAILABLE", "처리됐는지 확인하지 못했어요");
        JsonNode log = jsonLine(output, response.headers().firstValue("X-Trace-Id").orElseThrow());
        assertThat(log.get("event").asString()).isEqualTo("db_commit_unknown");
    }

    @Test
    void constraintViolationAtCommitStaysInternalError(CapturedOutput output) throws Exception {
        HttpResponse<String> response = AppTest.get(port, "/test/commit-violation");

        assertThat(response.statusCode()).isEqualTo(500);
        JsonNode log = jsonLine(output, response.headers().firstValue("X-Trace-Id").orElseThrow());
        assertThat(log.get("event").asString()).isEqualTo("unexpected_error");
        assertThat(log.get("stack_trace").asString()).contains("probe_deferred_v_key");
    }

    @Test
    void htmxRequestGetsOnlyTheErrorFragment() throws Exception {
        HttpResponse<String> response = AppTest.get(port, "/test/boom", "HX-Request", "true");

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(response.body())
                .contains("INTERNAL_ERROR", response.headers().firstValue("X-Trace-Id").orElseThrow())
                .doesNotContain("<html", "<head");
    }

    @Test
    void unknownAddressIsNotFoundPageEvenWhenJsonIsAccepted() throws Exception {
        for (String path : List.of("/nothing", "/error")) {
            HttpResponse<String> response = AppTest.get(port, path, "Accept", "application/json");

            assertThat(response.statusCode()).as(path).isEqualTo(404);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/html");
            assertThat(response.body())
                    .contains("NOT_FOUND", response.headers().firstValue("X-Trace-Id").orElseThrow());
        }
    }

    @Test
    void slowQueryIsCancelledAfterFiveSeconds(CapturedOutput output) throws Exception {
        long started = System.nanoTime();
        HttpResponse<String> response = AppTest.get(port, "/test/slow");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(response.body()).contains("SERVICE_UNAVAILABLE");
        assertThat(elapsedMs).isBetween(4_500L, 7_000L);
        String traceId = response.headers().firstValue("X-Trace-Id").orElseThrow();
        assertThat(jsonLine(output, traceId).get("event").asString()).isEqualTo("db_statement_timeout");
    }

    @Test
    void connectionPoolAndTimeoutsFollowTheDesign() throws Exception {
        HikariDataSource pool = dataSource.unwrap(HikariDataSource.class);
        assertThat(pool.getMaximumPoolSize()).isEqualTo(10);
        assertThat(pool.getConnectionTimeout()).isEqualTo(3000);
        assertThat(pool.getValidationTimeout()).isEqualTo(1000);
        assertThat(pool.getDataSourceProperties().getProperty("socketTimeout")).isEqualTo("10");
        assertThat(AppTest.get(port, "/test/settings").body())
                .contains("\"lock_timeout\":\"2s\"",
                        "\"idle_in_transaction_session_timeout\":\"10s\"",
                        "\"statement_timeout\":\"5s\"");
    }

    @Test
    void flywayAppliedSchemaAndSynonymsToEmptyPostgres() {
        assertThat(jdbc.sql("SHOW server_version").query(String.class).single()).startsWith("18.7");
        assertThat(jdbc.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
                .query(String.class).list()).containsExactly("1", "2");
        assertThat(jdbc.sql("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'
                """).query(String.class).list())
                .containsExactlyInAnyOrder("users", "consents", "blogs", "retired_handles", "images", "posts",
                        "post_drafts", "post_tags", "post_images", "object_deletions", "timelines",
                        "timeline_exclusions", "synonyms", "reports");
        assertThat(jdbc.sql("SELECT term FROM synonyms WHERE keyword = '여행' ORDER BY sort_order")
                .query(String.class).list()).containsExactly("호캉스", "숙소", "항공권", "투어", "다녀왔");
        assertThat(jdbc.sql("SELECT count(*) FROM synonyms").query(Long.class).single()).isEqualTo(21);
    }

    /** 새 스키마에서는 블로그 주소가 하나뿐이고 한 사람에게 블로그가 하나다. */
    @Test
    @Transactional
    void oneOwnerPerHandle() {
        long first = user("owner-1");
        blog(first, "same_handle");

        assertThatThrownBy(() -> blog(user("owner-2"), "same_handle"))
                .satisfies(e -> assertViolation(e, "23505", "blogs_handle_key"));
    }

    @Test
    @Transactional
    void oneBlogPerUser() {
        long owner = user("owner-1");
        blog(owner, "first_blog");

        assertThatThrownBy(() -> blog(owner, "second_blog"))
                .satisfies(e -> assertViolation(e, "23505", "blogs_user_id_key"));
    }

    @Test
    @Transactional
    void suspendedTimelineCannotBeShared() {
        long blog = blog(user("timeline-owner"), "timeline_blog");
        long timeline = jdbc.sql("""
                INSERT INTO timelines (blog_id, title, keywords_json, suspended_at, suspension_reason)
                VALUES (:blog, '여행', '["여행"]', now(), '권리침해 신고가 인정되었어요') RETURNING id
                """).param("blog", blog).query(Long.class).single();

        assertThatThrownBy(() -> jdbc.sql(
                        "UPDATE timelines SET visibility = 'UNLISTED', share_token = :token WHERE id = :id")
                .param("token", "a".repeat(22))
                .param("id", timeline)
                .update())
                .satisfies(e -> assertViolation(e, "23514", "timelines_check"));
    }

    /** 이미지가 든 글이 있는 회원을 지운다(설계 2.3). 지연 외래 키가 없으면 실패한다. */
    @Test
    void deletingMemberRemovesPostsAndQueuesImageFiles() {
        String key = "k".repeat(22);
        long user = user("leaving-member");
        long blog = blog(user, "leaving_blog");
        long image = jdbc.sql("""
                INSERT INTO images (blog_id, image_key, state, content_type, width, height, total_bytes)
                VALUES (:blog, :key, 'READY', 'image/png', 10, 10, 100) RETURNING id
                """).param("blog", blog).param("key", key).query(Long.class).single();
        long post = jdbc.sql("INSERT INTO posts (blog_id, client_key, cover_image_id) "
                        + "VALUES (:blog, gen_random_uuid(), :image) RETURNING id")
                .param("blog", blog).param("image", image).query(Long.class).single();
        jdbc.sql("INSERT INTO post_images (post_id, image_id, in_published, in_draft) VALUES (:post, :image, false, true)")
                .param("post", post).param("image", image).update();

        jdbc.sql("DELETE FROM users WHERE id = :id").param("id", user).update();

        assertThat(count("posts WHERE blog_id = " + blog)).isZero();
        assertThat(count("images WHERE blog_id = " + blog)).isZero();
        assertThat(count("post_images WHERE post_id = " + post)).isZero();
        assertThat(jdbc.sql("SELECT image_key FROM object_deletions").query(String.class).list()).contains(key);
    }

    private long count(String from) {
        return jdbc.sql("SELECT count(*) FROM " + from).query(Long.class).single();
    }

    private long user(String socialId) {
        return jdbc.sql("""
                INSERT INTO users (social_provider, social_id, nickname)
                VALUES ('LOCAL', :id, 'tester') RETURNING id
                """).param("id", socialId).query(Long.class).single();
    }

    private long blog(long user, String handle) {
        return jdbc.sql("INSERT INTO blogs (user_id, handle, name) VALUES (:user, :handle, '블로그') RETURNING id")
                .param("user", user).param("handle", handle).query(Long.class).single();
    }

    private static void assertViolation(Throwable error, String sqlState, String constraint) {
        Throwable root = error;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root).isInstanceOfSatisfying(SQLException.class, sql -> {
            assertThat(sql.getSQLState()).isEqualTo(sqlState);
            assertThat(sql.getMessage()).contains(constraint);
        });
    }

    private static JsonNode jsonLine(CapturedOutput output, String traceId) {
        JsonMapper mapper = JsonMapper.builder().build();
        Matcher lines = Pattern.compile("(?m)^\\{.*\\}$").matcher(output.getOut());
        while (lines.find()) {
            JsonNode node = mapper.readTree(lines.group());
            if (node.has("traceId") && node.get("traceId").asString().equals(traceId) && node.has("errorCode")) {
                return node;
            }
        }
        throw new AssertionError("추적 ID가 있는 JSON 로그가 없습니다: " + traceId);
    }
}
