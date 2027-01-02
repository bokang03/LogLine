package com.logline.domain.post;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.dev.LocalImageStorage;
import com.logline.domain.image.ImageTestBase;
import com.logline.domain.post.service.ContentInput;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 글 시험의 바탕. */
@Import(PostTestBase.Storage.class)
public abstract class PostTestBase extends ImageTestBase {

    public static final JsonMapper JSON = JsonMapper.builder().build();

    @TestConfiguration(proxyBeanMethods = false)
    public static class Storage {
        @Bean(REAL)
        LocalImageStorage realStorage() throws IOException {
            Path directory = Files.createTempDirectory("logline-posts");
            directory.toFile().deleteOnExit();
            return new LocalImageStorage(directory);
        }
    }

    public static Map<String, Object> content(String title, String body) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("mode", "RICH");
        content.put("title", title);
        content.put("bodyHtml", body);
        return content;
    }

    public static ContentInput input(String title, String body) {
        return new ContentInput("RICH", title, body, List.of(), null, null);
    }

    public static String createBody(UUID clientKey, Map<String, Object> content) {
        return JSON.writeValueAsString(Map.of("clientKey", clientKey, "content", content));
    }

    public static String draftBody(long version, Map<String, Object> content) {
        return JSON.writeValueAsString(Map.of("version", version, "content", content));
    }

    public static String publishBody(long version, UUID key, String visibility, Map<String, Object> content) {
        return JSON.writeValueAsString(
                Map.of("version", version, "publishKey", key, "visibility", visibility, "content", content));
    }

    /** 상태를 확인하고 본문을 돌려준다. */
    public static JsonNode ok(int status, HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        return response.body().isEmpty() ? null : ApiClient.json(response);
    }

    public static JsonNode refused(int status, String code, HttpResponse<String> response) {
        JsonNode body = ok(status, response);
        assertThat(body.get("errorCode").asString()).isEqualTo(code);
        return body;
    }

    public long create(ApiClient client, Map<String, Object> content) throws IOException, InterruptedException {
        return ok(201, client.write("POST", "/api/posts", createBody(UUID.randomUUID(), content)))
                .get("id").asLong();
    }

    public JsonNode detail(ApiClient client, long id) throws IOException, InterruptedException {
        return ok(200, client.get("/api/posts/" + id));
    }

    public JsonNode publish(ApiClient client, long id, long version, String visibility, Map<String, Object> content)
            throws IOException, InterruptedException {
        return ok(200, client.write("PUT", "/api/posts/" + id + "/publication",
                publishBody(version, UUID.randomUUID(), visibility, content)));
    }

    public String upload(ApiClient client) throws IOException, InterruptedException {
        return uploaded(client, jpeg()).get("imageKey").asString();
    }

    public static String img(String key) {
        return "<img src=\"/api/images/" + key + "\">";
    }

    public long memberId(String handle) {
        return db.sql("SELECT user_id FROM blogs WHERE handle = ?").param(handle).query(Long.class).single();
    }

    public Map<String, Object> postRow(long id) {
        return db.sql("SELECT state, visibility, title, body_html, tags_search, cover_image_id, event_date::text,"
                        + " published_at::text, edited_at::text, version, trashed_at::text, updated_at::text,"
                        + " share_token FROM posts WHERE id = ?")
                .param(id).query().singleRow();
    }

    /** 본문이 가리키는데 이미지가 없거나 연결이 없는 것 */
    public long brokenLinks() {
        return db.sql("""
                WITH bodies AS (
                    SELECT id AS post_id, body_html, true AS published FROM posts WHERE body_html IS NOT NULL
                    UNION ALL SELECT post_id, body_html, false FROM post_drafts)
                SELECT count(*) FROM bodies b
                CROSS JOIN LATERAL regexp_matches(b.body_html, 'src="/i/([A-Za-z0-9_-]{22})"', 'g') AS m(key)
                WHERE NOT EXISTS (SELECT 1 FROM images i JOIN post_images p ON p.image_id = i.id
                    WHERE i.image_key = m.key[1] AND p.post_id = b.post_id
                      AND CASE WHEN b.published THEN p.in_published ELSE p.in_draft END)
                """).query(Long.class).single();
    }
}
