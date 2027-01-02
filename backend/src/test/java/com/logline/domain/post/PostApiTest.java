package com.logline.domain.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.logline.ApiClient;
import com.logline.AppTest;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.domain.post.scheduler.PurgeTrash;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 설계 3.5의 글. */
class PostApiTest extends PostTestBase {

    @MockitoSpyBean
    BodySanitizer sanitizer;

    @MockitoSpyBean
    TransactionTemplate transactions;

    @Autowired
    PurgeTrash purge;

    @Test
    void createSaveAndRead() throws Exception {
        ApiClient client = member("s1", "writer");
        UUID clientKey = UUID.randomUUID();
        Map<String, Object> first = content("첫 글", "<p onclick=x()>안녕<script>1</script></p>");
        first.put("tags", List.of("#여행", "Java", "java"));
        first.put("eventDate", "2026-05-01");

        JsonNode created = ok(201, client.write("POST", "/api/posts", createBody(clientKey, first)));
        long id = created.get("id").asLong();
        assertThat(created.get("version").asLong()).isEqualTo(1);
        assertThat(created.get("bodyHtml").asString()).isEqualTo("<p>안녕</p>");
        assertThat(created.get("removed").toString()).contains("\"TAG\"", "\"script\"", "\"onclick\"");

        JsonNode again = ok(200, client.write("POST", "/api/posts", createBody(clientKey, first)));
        // 다시 보낸 요청은 이번에 지운 것이 없으므로 removed만 비어 있다.
        ObjectNode expected = (ObjectNode) created.deepCopy();
        expected.putArray("removed");
        assertThat(again).isEqualTo(expected);
        assertThat(count("posts")).isEqualTo(1);

        JsonNode detail = detail(client, id);
        assertThat(detail.get("state").asString()).isEqualTo("DRAFT");
        assertThat(detail.get("editing").get("tags").toString()).isEqualTo("[\"여행\",\"Java\"]");
        assertThat(detail.get("editing").get("eventDate").asString()).isEqualTo("2026-05-01");
        assertThat(detail.get("editing").get("bodyHtml").asString()).isEqualTo("<p>안녕</p>");
        assertThat(detail.get("share").get("url").isNull()).isTrue();

        JsonNode saved = ok(200, client.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(1, content("", "<p>고침</p>"))));
        assertThat(saved.get("version").asLong()).isEqualTo(2);
        assertThat(detail(client, id).get("editing").get("title").asString()).isEmpty();
        assertThat(detail(client, id).get("editing").get("tags").size()).isZero();
    }

    /** 2.2의 4. 임시저장은 발행본의 제목, 본문, 태그, 대표 이미지, 이미지 연결을 바꾸지 않는다(N4). */
    @Test
    void draftDoesNotChangeWhatIsPublished() throws Exception {
        ApiClient client = member("s1", "writer");
        String one = upload(client);
        String two = upload(client);
        Map<String, Object> published = content("발행 제목", "<p>발행 본문</p>" + img(one));
        published.put("tags", List.of("발행"));
        long id = create(client, published);
        JsonNode result = publish(client, id, 1, "PUBLIC", published);
        assertThat(result.get("share").get("url").asString())
                .isEqualTo("https://" + AppTest.BLOG_HOST + "/@writer/posts/" + id);
        Map<String, Object> before = postRow(id);
        assertThat(before.get("cover_image_id")).isNotNull();

        Map<String, Object> next = content("새 제목", "<p>새 본문</p>" + img(two));
        next.put("tags", List.of("새것"));
        ok(200, client.write("PUT", "/api/posts/" + id + "/draft", draftBody(2, next)));

        Map<String, Object> after = postRow(id);
        for (String column : new String[] {"title", "body_html", "tags_search", "cover_image_id", "published_at",
                "edited_at", "visibility"}) {
            assertThat(after.get(column)).as(column).isEqualTo(before.get(column));
        }
        assertThat(db.sql("SELECT count(*) FROM post_images WHERE in_published").query(Long.class).single())
                .isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM post_images WHERE in_draft").query(Long.class).single())
                .isEqualTo(1);
        assertThat(brokenLinks()).isZero();
        assertThat(detail(client, id).get("editing").get("title").asString()).isEqualTo("새 제목");
        assertThat(detail(client, id).get("hasDraft").asBoolean()).isTrue();

        // 임시저장 버리기(N5): 발행본으로 돌아가고 임시저장만 쓰던 이미지는 쓰지 않는 것이 된다.
        JsonNode discarded = ok(200, client.write("DELETE", "/api/posts/" + id + "/draft?version=3", null));
        assertThat(discarded.get("version").asLong()).isEqualTo(4);
        assertThat(discarded.get("editing").get("title").asString()).isEqualTo("발행 제목");
        assertThat(discarded.get("editing").get("tags").toString()).isEqualTo("[\"발행\"]");
        assertThat(discarded.get("editing").get("coverImageKey").isNull()).isTrue();
        assertThat(db.sql("SELECT count(*) FROM images WHERE unused_since IS NOT NULL").query(Long.class).single())
                .isEqualTo(1);
    }

    /** 2.2의 3. 응답을 놓친 발행을 다시 보내도 다른 창이 저장한 것을 덮어쓰지 않는다. */
    @Test
    void resentPublishDoesNotLetTheOldWindowOverwrite() throws Exception {
        ApiClient windowA = member("s1", "writer");
        ApiClient windowB = windowA.copy();
        Map<String, Object> mine = content("A의 글", "<p>A</p>");
        long id = create(windowA, mine);
        UUID publishKey = UUID.randomUUID();
        String publication = publishBody(1, publishKey, "UNLISTED", mine);

        JsonNode lost = ok(200, windowA.write("PUT", "/api/posts/" + id + "/publication", publication));
        ok(200, windowB.write("PUT", "/api/posts/" + id + "/draft", draftBody(2, content("B의 글", "<p>B</p>"))));
        JsonNode resent = ok(200, windowA.write("PUT", "/api/posts/" + id + "/publication", publication));

        assertThat(resent.get("version").asLong()).isEqualTo(2);
        assertThat(resent).isEqualTo(lost);
        JsonNode refused = refused(409, "EDIT_CONFLICT", windowA.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(resent.get("version").asLong(), content("A의 다음", "<p>A2</p>"))));
        assertThat(refused.get("details").get("latestVersion").asLong()).isEqualTo(3);
        assertThat(refused.get("details").get("savedAt").asString()).isNotBlank();
        assertThat(detail(windowA, id).get("editing").get("bodyHtml").asString()).isEqualTo("<p>B</p>");
    }

    /** 지시서 36. 같은 키에 다른 내용을 보내면 저장한 척하지 않고 저장되어 있는 내용을 준다. */
    @Test
    void resendWithOtherContentAnswersWithWhatIsStored() throws Exception {
        ApiClient client = member("s1", "writer");
        UUID clientKey = UUID.randomUUID();
        long id = ok(201, client.write("POST", "/api/posts", createBody(clientKey, content("글", "<p>안녕</p>"))))
                .get("id").asLong();

        JsonNode created = ok(200, client.write("POST", "/api/posts",
                createBody(clientKey, content("글", "<p>다른 내용</p><script>x</script>"))));
        assertThat(created.get("bodyHtml").asString())
                .isEqualTo(detail(client, id).get("editing").get("bodyHtml").asString())
                .isEqualTo("<p>안녕</p>");
        assertThat(created.get("removed").size()).isZero();

        String url = "/api/posts/" + id + "/publication";
        UUID publishKey = UUID.randomUUID();
        ok(200, client.write("PUT", url, publishBody(1, publishKey, "PUBLIC", content("글", "<p>발행</p>"))));
        String other = publishBody(1, publishKey, "PUBLIC", content("글", "<p>발행 뒤에 더 씀</p>"));
        JsonNode published = ok(200, client.write("PUT", url, other));
        assertThat(published.get("bodyHtml").asString())
                .isEqualTo(detail(client, id).get("editing").get("bodyHtml").asString())
                .isEqualTo("<p>발행</p>");

        // 임시저장이 생기면 만들기는 임시저장을, 발행은 발행본을 준다.
        ok(200, client.write("PUT", "/api/posts/" + id + "/draft", draftBody(2, content("글", "<p>임시</p>"))));
        assertThat(ok(200, client.write("POST", "/api/posts", createBody(clientKey, content("글", ""))))
                .get("bodyHtml").asString()).isEqualTo("<p>임시</p>");
        assertThat(ok(200, client.write("PUT", url, other)).get("bodyHtml").asString()).isEqualTo("<p>발행</p>");

        // 지금 보여 줄 수 없으면 빈 글이 아니라 null이다.
        db.sql("UPDATE posts SET sanitizer_version = 0 WHERE id = ?").param(id).update();
        doThrow(new RuleViolation(Rule.SANITIZE_FAILED)).when(sanitizer).restore(any(), anyInt());
        assertThat(ok(200, client.write("PUT", url, other)).get("bodyHtml").isNull()).isTrue();
        reset(sanitizer);
    }

    /** 만들기도 같다. 그리고 같은 clientKey, publishKey를 5번 보내도 글은 하나이고 응답이 같다(E14). */
    @Test
    void resentCreateReturnsTheFirstVersion() throws Exception {
        ApiClient windowA = member("s1", "writer");
        ApiClient windowB = windowA.copy();
        UUID clientKey = UUID.randomUUID();
        String creation = createBody(clientKey, content("A", "<p>A</p>"));
        JsonNode first = ok(201, windowA.write("POST", "/api/posts", creation));
        long id = first.get("id").asLong();
        ok(200, windowB.write("PUT", "/api/posts/" + id + "/draft", draftBody(1, content("B", "<p>B</p>"))));

        for (int i = 0; i < 4; i++) {
            // 버전과 저장 시각은 처음 값, 본문은 지금 저장되어 있는 것(B)이다.
            ObjectNode expected = (ObjectNode) first.deepCopy();
            expected.put("bodyHtml", "<p>B</p>");
            assertThat(ok(200, windowA.write("POST", "/api/posts", creation))).isEqualTo(expected);
        }
        refused(409, "EDIT_CONFLICT", windowA.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(1, content("A2", "<p>A2</p>"))));
        assertThat(detail(windowA, id).get("editing").get("bodyHtml").asString()).isEqualTo("<p>B</p>");

        String publication = publishBody(2, UUID.randomUUID(), "PUBLIC", content("B", "<p>B</p>"));
        String url = "/api/posts/" + id + "/publication";
        JsonNode published = ok(200, windowA.write("PUT", url, publication));
        for (int i = 0; i < 4; i++) {
            assertThat(ok(200, windowA.write("PUT", url, publication))).isEqualTo(published);
        }
        assertThat(count("posts")).isEqualTo(1);
        assertThat(postRow(id).get("version")).isEqualTo(3);
    }

    /** E13. 옛 version으로는 아무것도 바뀌지 않는다. */
    @Test
    void staleVersionChangesNothing() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", "<p>1</p>"));
        publish(client, id, 1, "PUBLIC", content("글", "<p>2</p>"));
        ok(200, client.write("PUT", "/api/posts/" + id + "/draft", draftBody(2, content("글", "<p>3</p>"))));
        Map<String, Object> post = postRow(id);
        JsonNode before = detail(client, id);

        refused(409, "EDIT_CONFLICT", client.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(2, content("x", "<p>x</p>"))));
        refused(409, "EDIT_CONFLICT", client.write("DELETE", "/api/posts/" + id + "/draft?version=2", null));
        refused(409, "EDIT_CONFLICT", client.write("PUT", "/api/posts/" + id + "/publication",
                publishBody(2, UUID.randomUUID(), "PRIVATE", content("x", "<p>x</p>"))));

        assertThat(postRow(id)).isEqualTo(post);
        assertThat(detail(client, id)).isEqualTo(before);
    }

    /** N5, N9. 공개 범위, 링크, 휴지통, 복원, 영구 삭제. */
    @Test
    void visibilityTrashAndPermanentDelete() throws Exception {
        ApiClient client = member("s1", "writer");
        long draft = create(client, content("", ""));
        String base = "/api/posts/" + draft;
        refused(409, "NOT_PUBLISHED", client.write("PUT", base + "/visibility", "{\"visibility\":\"PUBLIC\"}"));
        refused(409, "NOT_PUBLISHED", client.write("DELETE", base + "/draft?version=1", null));
        refused(409, "NOT_IN_TRASH", client.write("DELETE", base, null));

        long id = create(client, content("글", "<p>a</p>"));
        String post = "/api/posts/" + id;
        JsonNode published = publish(client, id, 1, "UNLISTED", content("글", "<p>a</p>"));
        String url = published.get("share").get("url").asString();
        assertThat(url).matches("https://" + AppTest.BLOG_HOST + "/p/[A-Za-z0-9_-]{22}");
        HttpRequest share = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/p/" + url.substring(url.lastIndexOf('/') + 1))).header("Host", AppTest.BLOG_HOST).build();
        assertThat(HttpClient.newHttpClient().send(share, HttpResponse.BodyHandlers.discarding()).statusCode())
                .isEqualTo(200);
        JsonNode renewed = ok(201, client.write("POST", post + "/share-link", null));
        assertThat(renewed.get("url").asString()).isNotEqualTo(url);
        JsonNode open = ok(200, client.write("PUT", post + "/visibility", "{\"visibility\":\"PRIVATE\"}"));
        assertThat(open.get("url").isNull()).isTrue();
        assertThat(postRow(id).get("share_token")).isNull();
        refused(409, "NOT_UNLISTED", client.write("POST", post + "/share-link", null));
        ok(200, client.write("PUT", post + "/visibility", "{\"visibility\":\"UNLISTED\"}"));
        Map<String, Object> before = postRow(id);

        ok(204, client.write("PUT", post + "/trash", null));
        String trashedAt = (String) postRow(id).get("trashed_at");
        ok(204, client.write("PUT", post + "/trash", null));
        assertThat(postRow(id).get("trashed_at")).isEqualTo(trashedAt);
        assertThat(detail(client, id).get("trashedAt").isNull()).isFalse();
        refused(409, "POST_TRASHED", client.write("PUT", post + "/draft", draftBody(2, content("x", ""))));
        refused(409, "POST_TRASHED", client.write("PUT", post + "/visibility", "{\"visibility\":\"PUBLIC\"}"));
        refused(409, "POST_TRASHED", client.write("POST", post + "/share-link", null));
        assertThat(list(client, "all").get("items").size()).isEqualTo(1);
        JsonNode trash = list(client, "trash").get("items").get(0);
        assertThat(trash.get("purgeAt").asString()).isNotBlank();

        ok(204, client.write("DELETE", post + "/trash", null));
        ok(204, client.write("DELETE", post + "/trash", null));
        assertThat(postRow(id)).isEqualTo(before);

        ok(204, client.write("PUT", post + "/trash", null));
        ok(204, client.write("DELETE", post, null));
        refused(404, "NOT_FOUND", client.get(post));
        assertThat(count("posts")).isEqualTo(1);
    }

    /** 게시 중단(운영자 기능은 10번 작업). 사유가 보이고 넓게 공개할 수 없다. */
    @Test
    void suspendedPostCannotBeShared() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", ""));
        publish(client, id, 1, "PRIVATE", content("글", ""));
        db.sql("UPDATE posts SET suspended_at = now(), suspension_reason = '열 글자가 넘는 중단 사유'").update();

        assertThat(detail(client, id).get("suspension").get("notice").asString()).isEqualTo("열 글자가 넘는 중단 사유");
        assertThat(list(client, "all").get("items").get(0).get("suspended").asBoolean()).isTrue();
        refused(409, "SHARING_BLOCKED",
                client.write("PUT", "/api/posts/" + id + "/visibility", "{\"visibility\":\"PUBLIC\"}"));
        refused(409, "SHARING_BLOCKED", client.write("PUT", "/api/posts/" + id + "/publication",
                publishBody(2, UUID.randomUUID(), "PUBLIC", content("글", ""))));
    }

    /** 2.3의 2. 이 글만 쓰던 이미지만 지운다. 다른 글의 발행본, 임시저장, 대표 이미지가 쓰면 남는다. */
    @Test
    void permanentDeleteKeepsImagesOthersUse() throws Exception {
        ApiClient client = member("s1", "writer");
        String only = upload(client);
        String inPublished = upload(client);
        String inDraft = upload(client);
        String asCover = upload(client);
        long long1 = create(client,
                content("지울 글", img(only) + img(inPublished) + img(inDraft) + img(asCover)));
        long kept = create(client, content("발행", img(inPublished)));
        publish(client, kept, 1, "PUBLIC", content("발행", img(inPublished)));
        create(client, content("임시", img(inDraft)));
        Map<String, Object> covered = content("대표", "");
        covered.put("coverImageKey", asCover);
        long coverPost = create(client, covered);
        publish(client, coverPost, 1, "PUBLIC", covered);
        assertThat(detail(client, coverPost).get("editing").get("coverImageKey").asString()).isEqualTo(asCover);
        long used = usedBytes("writer");

        ok(204, client.write("PUT", "/api/posts/" + long1 + "/trash", null));
        ok(204, client.write("DELETE", "/api/posts/" + long1, null));

        assertThat(db.sql("SELECT image_key FROM images").query(String.class).list())
                .containsExactlyInAnyOrder(inPublished, inDraft, asCover);
        assertThat(usedBytes("writer")).isEqualTo(sumOfImages("writer")).isLessThan(used);
        assertThat(count("object_deletions")).isPositive();
        assertThat(brokenLinks()).isZero();
    }

    /** 2.3의 3. 30일 지난 휴지통 글만 지우고, 한 글의 실패가 나머지를 막지 않는다. */
    @Test
    void purgeDeletesOnlyOldTrashAndGoesOnAfterAFailure() throws Exception {
        ApiClient client = member("s1", "writer");
        long first = create(client, content("1", ""));
        long second = create(client, content("2", ""));
        long young = create(client, content("3", ""));
        long live = create(client, content("4", ""));
        db.sql("UPDATE posts SET trashed_at = now() - interval '31 days' WHERE id IN (?, ?)")
                .params(first, second).update();
        db.sql("UPDATE posts SET trashed_at = now() - interval '29 days' WHERE id = ?").param(young).update();
        db.sql("CREATE FUNCTION refuse_delete() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'no'; END $$").update();
        db.sql("CREATE TRIGGER refuse BEFORE DELETE ON posts FOR EACH ROW WHEN (OLD.id = " + first
                + ") EXECUTE FUNCTION refuse_delete()").update();
        try {
            assertThat(purge.run()).isEqualTo(1);
        } finally {
            db.sql("DROP TRIGGER refuse ON posts").update();
            db.sql("DROP FUNCTION refuse_delete()").update();
        }
        assertThat(db.sql("SELECT id FROM posts ORDER BY id").query(Long.class).list())
                .containsExactly(first, young, live);
        assertThat(purge.run()).isEqualTo(1);
        assertThat(db.sql("SELECT id FROM posts ORDER BY id").query(Long.class).list())
                .containsExactly(young, live);
    }

    /** N8과 3.5: 쓸 수 없는 대표 이미지는 비우고 제거 목록에 넣는다. */
    @Test
    void unusableCoverIsDroppedAndListed() throws Exception {
        ApiClient other = member("s0", "other");
        String theirs = upload(other);
        ApiClient client = member("s1", "writer");
        Map<String, Object> content = content("글", img(theirs));
        content.put("coverImageKey", theirs);
        JsonNode inBody = ok(201, client.write("POST", "/api/posts", createBody(UUID.randomUUID(), content)));
        assertThat(inBody.get("removed").toString()).isEqualTo(
                "[{\"kind\":\"IMAGE\",\"name\":\"UNAVAILABLE\",\"count\":1}]");

        content = content("글", "");
        content.put("coverImageKey", "../not-a-key");
        JsonNode outside = ok(201, client.write("POST", "/api/posts", createBody(UUID.randomUUID(), content)));
        assertThat(outside.get("removed").toString()).contains("UNAVAILABLE");
        assertThat(detail(client, outside.get("id").asLong()).get("editing").get("coverImageKey").isNull()).isTrue();
        assertThat(count("post_images")).isZero();
    }

    /** 2.2의 2. 정화한 뒤 이미지가 없어지면 한 번만 다시 하고, 또 없어지면 503이다. */
    @Test
    void imageRemovedAfterSanitizing() throws Exception {
        ApiClient client = member("s1", "writer");
        String first = upload(client);
        String second = upload(client);
        long id = create(client, content("글", ""));
        AtomicInteger calls = new AtomicInteger();
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (calls.incrementAndGet() == 1) {
                db.sql("DELETE FROM images WHERE image_key = ?").param(first).update();
            }
            return result;
        }).when(sanitizer).sanitize(anyLong(), any(), any());

        JsonNode saved = ok(200, client.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(1, content("글", "<p>a</p>" + img(first) + img(second)))));
        assertThat(calls).hasValue(2);
        assertThat(saved.get("bodyHtml").asString()).doesNotContain(first).contains(second);
        assertThat(saved.get("removed").toString()).contains("UNAVAILABLE");
        assertThat(saved.get("version").asLong()).isEqualTo(2);
        assertThat(brokenLinks()).isZero();

        String third = upload(client);
        calls.set(0);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            db.sql("DELETE FROM images WHERE image_key = ?")
                    .param(calls.incrementAndGet() == 1 ? second : third).update();
            return result;
        }).when(sanitizer).sanitize(anyLong(), any(), any());
        // 두 번 모두 잠그기 전에 쓰던 이미지가 없어진다. 먼저 임시저장의 연결을 끊어야 지울 수 있다.
        db.sql("DELETE FROM post_images").update();
        refused(503, "BUSY", client.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(2, content("글", img(second) + img(third)))));
        assertThat(postRow(id).get("version")).isEqualTo(2);
        reset(sanitizer);
    }

    /** E11, E15: 입력 경계, 남의 글. */
    @Test
    void inputsAreCheckedBeforeTheDatabase() throws Exception {
        ApiClient client = member("s1", "writer");
        String odd = """
                {"clientKey":"%s","content":{"mode":"RICH","title":"\\u0000제\\ud800목\\udc00",
                "bodyHtml":"<p>a\\u0000b\\ud800c&#0;&#xD800;</p>","tags":["a\\u0000\\udfff"]}}
                """.formatted(UUID.randomUUID());
        JsonNode saved = ok(201, client.write("POST", "/api/posts", odd));
        assertThat(detail(client, saved.get("id").asLong()).get("editing").get("title").asString()).isEqualTo("제목");

        Map<String, Object> wrong = content("가".repeat(101), "");
        wrong.put("mode", "OTHER");
        wrong.put("tags", List.of("a".repeat(21)));
        wrong.put("eventDate", "2999-01-01");
        JsonNode refused = refused(422, "INVALID_INPUT",
                client.write("POST", "/api/posts", createBody(UUID.randomUUID(), wrong)));
        assertThat(refused.get("fields").toString()).contains("title", "mode", "tags", "eventDate");

        refused(422, "INVALID_INPUT", client.write("POST", "/api/posts", "{\"clientKey\":\"x\",\"content\":{}}"));
        refused(422, "INVALID_INPUT", client.write("POST", "/api/posts", "{\"clientKey\":"));
        refused(422, "INVALID_INPUT", client.write("POST", "/api/posts", "null"));
        long id = saved.get("id").asLong();
        refused(422, "INVALID_INPUT",
                client.write("PUT", "/api/posts/" + id + "/draft", draftBody(0, content("", ""))));
        refused(422, "INVALID_INPUT", client.write("PUT", "/api/posts/" + id + "/publication",
                publishBody(1, UUID.randomUUID(), "PUBLIC", content(" \u0000 ", ""))));
        refused(422, "INVALID_INPUT", client.get("/api/posts?filter=nope"));
        refused(422, "INVALID_INPUT", client.get("/api/posts?cursor=zzzz"));
        refused(422, "INVALID_INPUT", client.get("/api/posts?cursor=" + "a".repeat(201)));
        refused(413, "PAYLOAD_TOO_LARGE", client.write("POST", "/api/posts",
                createBody(UUID.randomUUID(), content("", "a".repeat(2 * 1024 * 1024)))));
        refused(422, "BODY_TOO_LONG", client.write("POST", "/api/posts",
                createBody(UUID.randomUUID(), content("", "<p>" + "a".repeat(513_000) + "</p>"))));
        assertThat(count("posts")).isEqualTo(1);
    }

    @Test
    void othersPostsLookMissing() throws Exception {
        ApiClient owner = member("s1", "writer");
        long id = create(owner, content("글", "<p>a</p>"));
        publish(owner, id, 1, "UNLISTED", content("글", "<p>a</p>"));
        ApiClient other = member("s2", "other");
        Map<String, Object> before = postRow(id);
        String post = "/api/posts/" + id;

        List<HttpResponse<String>> responses = new ArrayList<>();
        responses.add(other.get(post));
        responses.add(other.write("PUT", post + "/draft", draftBody(2, content("x", ""))));
        responses.add(other.write("DELETE", post + "/draft?version=2", null));
        responses.add(other.write("PUT", post + "/publication",
                publishBody(2, UUID.randomUUID(), "PUBLIC", content("x", ""))));
        responses.add(other.write("PUT", post + "/visibility", "{\"visibility\":\"PRIVATE\"}"));
        responses.add(other.write("POST", post + "/share-link", null));
        responses.add(other.write("PUT", post + "/trash", null));
        responses.add(other.write("DELETE", post + "/trash", null));
        responses.add(other.write("DELETE", post, null));
        responses.add(owner.get("/api/posts/999999999"));

        Set<String> messages = new HashSet<>();
        for (HttpResponse<String> response : responses) {
            messages.add(refused(404, "NOT_FOUND", response).get("message").asString());
        }
        assertThat(messages).hasSize(1);
        assertThat(postRow(id)).isEqualTo(before);
        assertThat(list(other, "all").get("items").size()).isZero();

        ApiClient anonymous = client();
        refused(401, "LOGIN_REQUIRED", anonymous.get("/api/posts"));
        refused(401, "LOGIN_REQUIRED", anonymous.get(post));
        refused(403, "CSRF_INVALID", owner.send("PUT", post + "/trash", null));
    }

    @Test
    void listPagesByLastChangeWithoutRepeats() throws Exception {
        ApiClient client = member("s1", "writer");
        long blog = db.sql("SELECT id FROM blogs").query(Long.class).single();
        db.sql("INSERT INTO posts (blog_id, client_key, updated_at) SELECT ?, gen_random_uuid(),"
                + " timestamptz '2026-01-01' + (n / 3) * interval '1 microsecond' FROM generate_series(1, 65) n")
                .param(blog).update();

        Set<Long> seen = new HashSet<>();
        List<Integer> sizes = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page = ok(200, client.get("/api/posts" + (cursor == null ? "" : "?cursor=" + cursor)));
            page.get("items").forEach(item -> assertThat(seen.add(item.get("id").asLong())).isTrue());
            sizes.add(page.get("items").size());
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(sizes).containsExactly(30, 30, 5);
        assertThat(list(client, "draft").get("items").size()).isEqualTo(30);
        assertThat(list(client, "published").get("items").size()).isZero();
    }

    @Test
    void createIsLimitedPerHourAndPerMember() throws Exception {
        ApiClient client = member("s1", "writer");
        String body = createBody(UUID.randomUUID(), content("", ""));
        ok(201, client.write("POST", "/api/posts", body));
        for (int i = 0; i < 59; i++) {
            ok(200, client.write("POST", "/api/posts", body));
        }
        HttpResponse<String> over = client.write("POST", "/api/posts", body);
        refused(429, "TOO_MANY_REQUESTS", over);
        assertThat(over.headers().firstValue("Retry-After")).isPresent();
        ok(201, member("s2", "other").write("POST", "/api/posts", body));
    }

    /** 저장해 둔 본문을 안전하게 보여 줄 수 없으면 bodyHtml은 null이다. */
    @Test
    void unshowableBodyIsNullNotEmpty() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", "<p>a</p>"));
        db.sql("UPDATE post_drafts SET sanitizer_version = 0").update();
        doThrow(new RuleViolation(Rule.SANITIZE_FAILED)).when(sanitizer).restore(any(), anyInt());

        assertThat(detail(client, id).get("editing").get("bodyHtml").isNull()).isTrue();
        reset(sanitizer);
    }

    @Test
    void contractExamplesMatch() throws Exception {
        ApiClient client = member("s1", "writer");
        UUID clientKey = UUID.randomUUID();
        Map<String, Object> content = content("첫 글", "<p>안녕<script>1</script></p>");
        content.put("tags", List.of("여행"));
        content.put("eventDate", "2026-05-01");
        JsonNode saved = ok(201, client.write("POST", "/api/posts", createBody(clientKey, content)));
        long id = saved.get("id").asLong();
        matches("save", saved, "id", "savedAt");
        JsonNode published = publish(client, id, 1, "PUBLIC", content);
        matches("publish", published, "id", "savedAt", "publishedAt", "share.url");
        matches("detail", detail(client, id), "id", "savedAt", "publishedAt", "share.url");
        matches("list", list(client, "all"), "items.0.id", "items.0.publishedAt", "items.0.updatedAt");
        matches("share", ok(200, client.write("PUT", "/api/posts/" + id + "/visibility",
                "{\"visibility\":\"UNLISTED\"}")), "url");
    }

    /** E21: DB가 멈추면 4초 안에 503이고, 커밋했는지 모를 때 같은 키로 다시 보내도 글은 하나다. */
    @Test
    void databaseOutageAndUnknownCommit() throws Exception {
        ApiClient client = member("s1", "writer");
        String token = client.token();
        String body = createBody(UUID.randomUUID(), content("글", "<p>a</p>"));
        var docker = POSTGRES.getDockerClient();
        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            long started = System.nanoTime();
            HttpResponse<String> response = client.send("POST", "/api/posts", body, "Origin", ApiClient.ORIGIN,
                    "X-CSRF-TOKEN", token, "Content-Type", "application/json");
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        awaitDatabase();
        assertThat(count("posts")).isZero();

        AtomicBoolean cut = new AtomicBoolean(true);
        doAnswer(call -> {
            Object result = call.callRealMethod();
            if (cut.get() && count("posts") == 1) {
                cut.set(false);
                throw new TransactionSystemException("Could not commit JDBC transaction: JDBC commit failed",
                        new SQLException("cut", "08006"));
            }
            return result;
        }).when(transactions).execute(any());
        JsonNode unknown = refused(503, "SERVICE_UNAVAILABLE", client.write("POST", "/api/posts", body));
        assertThat(unknown.get("message").asString()).startsWith("처리됐는지");
        assertThat(count("posts")).isEqualTo(1);
        JsonNode resent = ok(200, client.write("POST", "/api/posts", body));
        assertThat(resent.get("version").asLong()).isEqualTo(1);
        assertThat(count("posts")).isEqualTo(1);
        reset(transactions);
    }

    private void awaitDatabase() throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            try {
                count("posts");
                return;
            } catch (RuntimeException e) {
                Thread.sleep(200);
            }
        }
    }

    @Test
    void previewResponseMatchesTheContract() throws Exception {
        ApiClient client = member("s1", "writer");
        long id = create(client, content("글", "<p>a</p>"));
        matches("preview", ok(201, client.write("POST", "/api/posts/" + id + "/previews", "{\"source\":\"DRAFT\"}")),
                "url", "expiresAt");
    }

    private JsonNode list(ApiClient client, String filter) throws IOException, InterruptedException {
        return ok(200, client.get("/api/posts?filter=" + filter));
    }

    /** contract/post.json의 예시와 같다. 매번 달라지는 값은 문자열인지만 본다. React 시험도 이 파일을 읽는다. */
    private static void matches(String name, JsonNode actual, String... varying) throws IOException {
        JsonNode expected = JSON.readTree(Files.readString(
                Path.of(System.getProperty("logline.test.contract"), "post.json"))).get(name);
        JsonNode copy = actual.deepCopy();
        for (String path : varying) {
            String[] parts = path.split("\\.");
            JsonNode from = copy;
            JsonNode example = expected;
            for (int i = 0; i < parts.length - 1; i++) {
                from = parts[i].matches("\\d+") ? from.get(Integer.parseInt(parts[i])) : from.get(parts[i]);
                example = parts[i].matches("\\d+") ? example.get(Integer.parseInt(parts[i])) : example.get(parts[i]);
            }
            String last = parts[parts.length - 1];
            assertThat(from.get(last).isNull()).as(path).isFalse();
            ((ObjectNode) from).set(last, example.get(last));
        }
        assertThat(copy).as(name).isEqualTo(expected);
    }
}
