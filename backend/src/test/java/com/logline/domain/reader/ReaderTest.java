package com.logline.domain.reader;

import static com.logline.AppTest.APP_HOST;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.logline.ApiClient;
import com.logline.domain.post.repository.PostDetails;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.security.PreviewTokens;
import java.io.IOException;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/** 방문자 화면, 이미지, 미리보기(설계 3.2, 3.5, 5.4). 조건 표는 ReaderVisibilityTest가 본다. */
@TestPropertySource(properties = "logline.reader.miss-limit=100000")
class ReaderTest extends ReaderTestBase {

    @MockitoSpyBean
    BodySanitizer sanitizer;

    @Autowired
    PostDetails details;

    @Autowired
    PreviewTokens previews;

    private long published(ApiClient owner, String visibility, Map<String, Object> content) throws Exception {
        long id = create(owner, content);
        publish(owner, id, 1, visibility, content);
        return id;
    }

    private static String previewPath(JsonNode issued) {
        return issued.get("url").asString().substring(("https://" + BLOG_HOST).length());
    }

    private JsonNode preview(ApiClient owner, long id, String source) throws Exception {
        return ok(201, owner.write("POST", "/api/posts/" + id + "/previews",
                JSON.writeValueAsString(Map.of("source", source))));
    }

    /** 이유와 관계없이 상태, 본문, 헤더가 같다. */
    @Test
    void everyReasonForNotShowingLooksTheSame() throws Exception {
        ApiClient owner = member("s1", "writer");
        long hidden = published(owner, "PRIVATE", content("숨김", "<p>a</p>"));
        long trashed = published(owner, "PUBLIC", content("버림", "<p>a</p>"));
        ok(204, owner.write("PUT", "/api/posts/" + trashed + "/trash", null));
        long shared = published(owner, "UNLISTED", content("링크", "<p>a</p>"));
        String missing = "/@writer/posts/999999";

        String expected = normalized(visit(missing));
        for (String path : List.of("/@writer/posts/" + hidden, "/@writer/posts/" + trashed,
                "/@writer/posts/" + shared, "/@nobody_here/posts/1", "/@writer/posts/0",
                "/@writer/posts/99999999999999999999", "/@writer/posts/-1", "/@writer/posts/abc")) {
            assertThat(normalized(visit(path))).as(path).isEqualTo(expected);
        }
        String noKey = normalized(visit("/i/AAAAAAAAAAAAAAAAAAAAAA"));
        assertThat(normalized(visit("/i/short"))).isEqualTo(noKey);
        assertThat(noKey).isEqualTo(expected);
    }

    private static String normalized(HttpResponse<byte[]> response) {
        Map<String, List<String>> headers = new java.util.TreeMap<>(response.headers().map());
        headers.remove("x-trace-id");
        headers.remove("date");
        headers.remove("content-length");
        String body = text(response).replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "TRACE")
                .replaceAll("target=[^\"]*\"", "target=PATH\"");
        return response.statusCode() + " " + headers + " " + body;
    }

    @Test
    void brokenAddressesAreNeverServerErrors() throws Exception {
        ApiClient owner = member("s1", "writer");
        published(owner, "PUBLIC", content("글", "<p>a</p>"));
        Map<String, Integer> statuses = new java.util.LinkedHashMap<>();
        for (String path : List.of("/@writer%00", "/@%00writer/posts/1", "/@writer/posts/%00", "/@writer/posts/%zz",
                "/@writer?tag=%00", "/@writer?tag=%zz", "/@writer?tag=", "/@writer?tag=aaaaaaaaaaaaaaaaaaaaa",
                "/@writer?cursor=%00", "/@writer?cursor=zz", "/@writer?cursor=%zz",
                "/@writer?cursor=" + "A".repeat(300), "/@writer?cursor=OTk5OTk5OTk5OTk5OTk5OTkuMQ",
                "/p/%00", "/p/%zz", "/i/%00", "/preview/%00", "/preview/1.D.1.x", "/@writer/posts/1e3",
                "/i/AAAAAAAAAAAAAAAAAAAAAA?size=%00", "/i/AAAAAAAAAAAAAAAAAAAAAA?p=99999999999999999999&k=x",
                "/i/AAAAAAAAAAAAAAAAAAAAAA?v=%00")) {
            statuses.put(path, raw(path));
        }
        System.out.println("broken addresses " + statuses);
        // 마지막 cursor는 형식이 맞는 먼 미래의 값이라 목록이 나온다.
        assertThat(statuses.values()).allMatch(status -> status == 404 || status == 422 || status == 400 || status == 200);
        assertThat(statuses.values().stream().filter(status -> status == 200)).hasSize(1);
        assertThat(statuses.get("/@writer?tag=%00")).isEqualTo(422);
        assertThat(statuses.get("/@writer?cursor=zz")).isEqualTo(422);
        assertThat(statuses.get("/@writer?tag=%zz")).isEqualTo(422);
        assertThat(statuses.get("/@writer/posts/%00")).isIn(400, 404);
    }

    /** 잘못된 % 표기는 HTTP 클라이언트가 보내지 못하므로 소켓으로 보낸다. */
    private int raw(String path) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", serverPort)) {
            socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: " + BLOG_HOST
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            String line = new String(socket.getInputStream().readNBytes(15), StandardCharsets.US_ASCII);
            return Integer.parseInt(line.substring(9, 12));
        }
    }

    /** E8, E9: 좁히면 다음 요청부터 글과 이미지가 404이고, 캐시 검증 요청에도 304가 아니다. */
    @Test
    void narrowingTakesEffectOnTheNextRequest() throws Exception {
        ApiClient owner = member("s1", "writer");
        String key = upload(owner);
        long id = published(owner, "PUBLIC", content("글", "<p>a</p>" + img(key)));
        String url = "/@writer/posts/" + id;
        page(url);
        var image = visit("/i/" + key);
        assertThat(image.statusCode()).isEqualTo(200);
        String etag = image.headers().firstValue("ETag").orElseThrow();
        assertThat(image.headers().firstValue("Cache-Control")).hasValue("private, no-cache");
        assertThat(image.headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(status("/i/" + key, "If-None-Match", etag)).isEqualTo(304);
        var thumb = visit("/i/" + key + "?size=thumb");
        assertThat(thumb.statusCode()).isEqualTo(200);
        assertThat(thumb.headers().firstValue("ETag").orElseThrow()).isNotEqualTo(etag);
        assertThat(status("/i/" + key + "?size=big")).isEqualTo(422);

        ok(200, owner.write("PUT", "/api/posts/" + id + "/visibility", "{\"visibility\":\"PRIVATE\"}"));
        assertThat(status(url)).isEqualTo(404);
        assertThat(status("/i/" + key, "If-None-Match", etag)).isEqualTo(404);

        JsonNode share = ok(200, owner.write("PUT", "/api/posts/" + id + "/visibility",
                "{\"visibility\":\"UNLISTED\"}"));
        String first = "/p/" + token(share.get("url").asString());
        var shared = visit(first);
        assertThat(shared.headers().firstValue("X-Robots-Tag")).hasValue("noindex, nofollow");
        String signed = sources(text(shared)).getFirst();
        assertThat(signed).startsWith("/i/" + key + "?p=" + id + "&k=");
        var seen = visit(signed);
        assertThat(seen.statusCode()).isEqualTo(200);
        assertThat(status(signed, "If-None-Match", etag)).isEqualTo(304);
        assertThat(status("/i/" + key, "If-None-Match", etag)).isEqualTo(404);
        assertThat(status(signed.substring(0, signed.length() - 1) + (signed.endsWith("A") ? "B" : "A")))
                .isEqualTo(404);
        // 이미지 서명은 미리보기 토큰이 아니고, 그 반대도 아니다.
        assertThat(status("/preview/" + signed.substring(signed.indexOf("&k=") + 3))).isEqualTo(404);
        assertThat(status("/i/" + key + "?p=" + id + "&k=" + preview(owner, id, "PUBLISHED").get("url").asString()
                .replaceAll(".*\\.", ""))).isEqualTo(404);

        ok(201, owner.write("POST", "/api/posts/" + id + "/share-link", null));
        assertThat(status(first)).isEqualTo(404);
        assertThat(status(signed, "If-None-Match", etag)).isEqualTo(404);
    }

    @Test
    void previewShowsTheChosenContentForTenMinutes() throws Exception {
        ApiClient owner = member("s1", "writer");
        String shown = upload(owner);
        String drafted = upload(owner);
        long id = published(owner, "PRIVATE", content("발행 제목", "<p>발행본문</p>" + img(shown)));
        ok(200, owner.write("PUT", "/api/posts/" + id + "/draft",
                draftBody(2, content("임시 제목", "<p>임시본문</p>" + img(drafted)))));

        JsonNode issued = preview(owner, id, "DRAFT");
        var response = visit(previewPath(issued));
        assertThat(response.statusCode()).isEqualTo(200);
        String draft = text(response);
        assertThat(draft).contains("임시 제목", "임시본문").doesNotContain("발행본문");
        assertThat(response.headers().firstValue("Content-Security-Policy").orElseThrow())
                .contains("frame-ancestors https://" + APP_HOST).contains("script-src 'none'");
        assertThat(response.headers().firstValue("X-Robots-Tag")).hasValue("noindex, nofollow");
        // 토큰을 다른 주소(신고 링크)로 넘기지 않는다.
        String token = previewPath(issued).substring("/preview/".length());
        assertThat(draft.replaceAll("src=\"/i/[^\"]*\"", "")).doesNotContain(token);
        assertThat(visit("/@writer").headers().firstValue("Content-Security-Policy").orElseThrow())
                .contains("frame-ancestors 'none'");

        String draftImage = sources(draft).getFirst();
        assertThat(status(draftImage)).isEqualTo(200);
        String published = text(visit(previewPath(preview(owner, id, "PUBLISHED"))));
        assertThat(published).contains("발행 제목", "발행본문").doesNotContain("임시본문");
        String publishedImage = sources(published).getFirst();
        assertThat(status(publishedImage)).isEqualTo(200);
        // 발행본 토큰으로 임시저장의 이미지를, 임시 토큰으로 발행본만의 이미지를 볼 수 없다.
        assertThat(status(publishedImage.replace(shown, drafted))).isEqualTo(404);
        assertThat(status(draftImage.replace(drafted, shown))).isEqualTo(404);
        // 종류를 바꾸거나 글 번호, 만료를 바꾼 토큰
        for (String changed : List.of(token.replace(".D.", ".P."), "9" + token, token.replaceFirst("\\.(\\d+)\\.([^.]+)$",
                ".99999999999.$2"), token.substring(0, token.length() - 1))) {
            assertThat(status("/preview/" + changed)).as(changed).isEqualTo(404);
        }

        advance(Duration.ofMinutes(10).plusSeconds(1));
        assertThat(status(previewPath(issued))).isEqualTo(404);
        assertThat(status(draftImage)).isEqualTo(404);
    }

    @Test
    void previewsAreRefusedWhenThereIsNothingOrTheyAreNotYours() throws Exception {
        ApiClient owner = member("s1", "writer");
        ApiClient other = member("s2", "other");
        long draft = create(owner, content("글", "<p>a</p>"));
        String url = "/api/posts/" + draft + "/previews";
        refused(409, "PREVIEW_UNAVAILABLE", owner.write("POST", url, "{\"source\":\"PUBLISHED\"}"));
        refused(422, "INVALID_INPUT", owner.write("POST", url, "{\"source\":\"x\"}"));
        refused(404, "NOT_FOUND", other.write("POST", url, "{\"source\":\"DRAFT\"}"));
        String path = previewPath(preview(owner, draft, "DRAFT"));
        ok(204, owner.write("PUT", "/api/posts/" + draft + "/trash", null));
        refused(409, "PREVIEW_UNAVAILABLE", owner.write("POST", url, "{\"source\":\"DRAFT\"}"));
        assertThat(status(path)).isEqualTo(404);
        ok(204, owner.write("DELETE", "/api/posts/" + draft + "/trash", null));
        suspendPost(draft, true);
        refused(409, "PREVIEW_UNAVAILABLE", owner.write("POST", url, "{\"source\":\"DRAFT\"}"));
    }

    @Test
    void userTextIsNeverHtmlAndAnUnshowableBodyIsSaidSo() throws Exception {
        ApiClient owner = member("s1", "writer");
        String evil = "\"><script>x</script>";
        db.sql("UPDATE blogs SET name = ?, intro = ?").params(evil, "<img src=x onerror=alert(1)>").update();
        Map<String, Object> content = content(evil, "<p>[[${7*7}]] {{x}} ${7*7}</p>");
        content.put("tags", List.of("<b>", "a&b#c"));
        long id = published(owner, "PUBLIC", content);

        String post = page("/@writer/posts/" + id);
        String list = page("/@writer");
        for (String html : List.of(post, list)) {
            assertThat(html).doesNotContain("<script", "<img src=x", "<b>").contains("&lt;script&gt;", "&lt;b&gt;");
        }
        assertThat(post).contains("[[${7*7}]] {{x}} ${7*7}").doesNotContain("49");
        // 태그 링크를 따라가면 그 태그의 글이 나온다.
        Matcher link = Pattern.compile("href=\"(/@writer\\?tag=a[^\"]*)\"").matcher(post);
        assertThat(link.find()).isTrue();
        assertThat(page(link.group(1).replace("&amp;", "&"))).contains("/posts/" + id);

        db.sql("UPDATE posts SET sanitizer_version = 0").update();
        doThrow(new RuleViolation(Rule.SANITIZE_FAILED)).when(sanitizer).restore(any(), anyInt());
        String broken = page("/@writer/posts/" + id);
        assertThat(broken).contains("이 글을 지금 표시할 수 없어요.").doesNotContain("7*7}] {{");
        reset(sanitizer);
    }

    /** 본문을 HTML로 넣는 곳은 글 화면의 한 줄뿐이다. */
    @Test
    void onlyOneLineOfAllTemplatesInsertsHtml() throws Exception {
        // 시험은 작업 폴더가 따로라서 빌드에 담긴 화면 틀을 읽는다.
        Path templates = Path.of(getClass().getResource("/templates/blog/frame.html").toURI()).getParent().getParent();
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(templates)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                for (String line : Files.readAllLines(file)) {
                    // th:utext, data-th-utext, [(...)]는 모두 글자를 HTML로 넣는다.
                    if (line.matches(".*(utext|\\[\\(|th:inline=\"none\").*")) {
                        found.add(templates.relativize(file).toString().replace('\\', '/') + ": " + line.strip());
                    }
                }
            }
        }
        assertThat(found).containsExactly("blog/frame.html: <article th:if=\"${body != null}\" th:utext=\"${body}\">"
                + "</article>");
    }

    @Test
    void listIsPagedFilteredByTagAndThemed() throws Exception {
        ApiClient owner = member("s1", "writer");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            Map<String, Object> content = content("글 " + i, "<p>a</p>");
            content.put("tags", List.of(i % 2 == 0 ? "Even" : "odd"));
            if (i == 0) {
                content.put("eventDate", "2001-02-03");
            }
            ids.add(published(owner, "PUBLIC", content));
        }
        String first = page("/@writer");
        assertThat(first).contains("글 22").contains("발행일").containsPattern("theme-basic(-[0-9a-f]+)?\\.css");
        assertThat(Pattern.compile("class=\"card\"").matcher(first).results().count()).isEqualTo(20);
        Matcher next = Pattern.compile("href=\"(/@writer\\?cursor=[^\"]+)\"").matcher(first);
        assertThat(next.find()).isTrue();
        String second = page(next.group(1));
        assertThat(Pattern.compile("class=\"card\"").matcher(second).results().count()).isEqualTo(3);
        assertThat(second).contains("2001-02-03").doesNotContain("다음 글");
        assertThat(Pattern.compile("class=\"card\"").matcher(page("/@writer?tag=even")).results().count())
                .isEqualTo(12);
        assertThat(Pattern.compile("class=\"card\"").matcher(page("/@writer?tag=%23EVEN")).results().count())
                .isEqualTo(12);

        for (String theme : List.of("PAPER", "NIGHT", "BASIC")) {
            db.sql("UPDATE blogs SET theme = ?").param(theme).update();
            String css = "/assets/blog/theme-" + theme.toLowerCase(java.util.Locale.ROOT) + ".css";
            String hashed = "theme-" + theme.toLowerCase(java.util.Locale.ROOT) + "(-[0-9a-f]+)?\\.css";
            assertThat(page("/@writer")).containsPattern(hashed);
            assertThat(page("/@writer/posts/" + ids.getLast())).containsPattern(hashed);
            assertThat(status(css)).isEqualTo(200);
        }
        db.sql("UPDATE blogs SET intro = '가려질 소개', name = '가려질 이름', profile_suspended_at = now(),"
                + " suspension_reason = '시험으로 소개를 중단합니다'").update();
        assertThat(page("/@writer")).contains("@writer").doesNotContain("가려질");
    }

    /** 리뷰 7의 수정 */
    @Test
    void trashedPostsHaveNoShareUrlAndStateChangesAreLimited() throws Exception {
        ApiClient owner = member("s1", "writer");
        long draft = create(owner, content("글", "<p>a</p>"));
        assertThat(details.publishedBody(db.sql("SELECT id FROM blogs").query(Long.class).single(), draft)).isEmpty();
        long id = published(owner, "UNLISTED", content("글", "<p>a</p>"));
        ok(204, owner.write("PUT", "/api/posts/" + id + "/trash", null));
        assertThat(detail(owner, id).get("share").get("url").isNull()).isTrue();
        ok(204, owner.write("DELETE", "/api/posts/" + id + "/trash", null));
        assertThat(detail(owner, id).get("share").get("url").asString()).contains("/p/");

        int limited = 0;
        String token = owner.token();
        for (int i = 0; i < 125; i++) {
            var response = owner.send("PUT", "/api/posts/" + id + "/trash", null, "Origin", ApiClient.ORIGIN,
                    "X-CSRF-TOKEN", token);
            if (response.statusCode() == 429) {
                assertThat(response.headers().firstValue("Retry-After")).isPresent();
                limited++;
            }
        }
        // 앞의 휴지통, 복원 2회를 합쳐 120회까지다.
        assertThat(limited).isEqualTo(7);
        refused(429, "TOO_MANY_REQUESTS", owner.write("POST", "/api/posts/" + id + "/previews",
                "{\"source\":\"DRAFT\"}"));
    }

    @ExtendWith(OutputCaptureExtension.class)
    @Test
    void tokensAndSignaturesAreNotLogged(CapturedOutput output) throws Exception {
        ApiClient owner = member("s1", "writer");
        String key = upload(owner);
        long id = create(owner, content("비밀제목", "<p>비밀본문</p>" + img(key)));
        JsonNode result = publish(owner, id, 1, "UNLISTED", content("비밀제목", "<p>비밀본문</p>" + img(key)));
        String token = token(result.get("share").get("url").asString());
        String signed = sources(page("/p/" + token)).getFirst();
        status(signed);
        String preview = previewPath(preview(owner, id, "PUBLISHED")).substring("/preview/".length());
        status("/preview/" + preview);
        status("/preview/" + preview + "x");
        storage.real.list().forEach(file -> storage.real.delete(file.name()));
        assertThat(status(signed)).isEqualTo(404);

        assertThat(output.getAll()).doesNotContain(token, signed.substring(signed.indexOf("&k=") + 3), preview,
                "비밀제목", "비밀본문");
    }

}
