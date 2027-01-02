package com.logline.domain.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.global.security.PreviewTokens;
import com.logline.global.security.Signatures;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 조건 표 전체(설계 4.3, 5.4). 공개 범위 3 × 휴지통 2 × 글 중단 2 × 블로그 중단 2 × 발행 여부의 모든 글을
 * 만들고 글 주소, 목록, 링크 공유, /i/(본문, 대표, 임시저장의 이미지), 오픈그래프, 미리보기를 확인한다.
 * 발행 전 글은 DB 제약으로 비공개만 있으므로 8가지, 발행한 글은 24가지다.
 */
@TestPropertySource(properties = "logline.reader.miss-limit=100000")
class ReaderVisibilityTest extends ReaderTestBase {

    @Autowired
    Signatures signatures;

    @Autowired
    PreviewTokens previews;

    private record Made(long id, boolean published, String visibility, boolean trashed, boolean suspended,
            String token, String body, String cover, String draftOnly) {
    }

    @Test
    void everyCombinationShowsOnlyWhatTheTableAllows() throws Exception {
        ApiClient owner = member("s1", "writer");
        List<Made> posts = new ArrayList<>();
        for (boolean published : new boolean[] {true, false}) {
            for (String visibility : published ? new String[] {"PUBLIC", "UNLISTED", "PRIVATE"}
                    : new String[] {"PRIVATE"}) {
                for (boolean trashed : new boolean[] {false, true}) {
                    for (boolean suspended : new boolean[] {false, true}) {
                        posts.add(make(owner, published, visibility, trashed, suspended));
                    }
                }
            }
        }
        assertThat(posts).hasSize(16);

        List<String> wrong = new ArrayList<>();
        for (boolean blogSuspended : new boolean[] {false, true}) {
            suspendBlog(blogSuspended);
            var listResponse = visit("/@writer");
            assertThat(listResponse.statusCode()).isEqualTo(blogSuspended ? 404 : 200);
            String list = text(listResponse);
            for (Made post : posts) {
                check(post, blogSuspended, list, wrong);
            }
        }
        assertThat(wrong).isEmpty();
    }

    private Made make(ApiClient owner, boolean published, String visibility, boolean trashed, boolean suspended)
            throws Exception {
        String body = upload(owner);
        String cover = upload(owner);
        String draftOnly = upload(owner);
        String name = (published ? "P" : "D") + "-" + visibility + "-" + trashed + "-" + suspended;
        Map<String, Object> content = content("제목 " + name, "<p>본문 " + name + "</p>" + img(body));
        content.put("coverImageKey", cover);
        content.put("tags", List.of("t" + Math.abs(name.hashCode())));
        long id;
        String token = null;
        if (published) {
            id = create(owner, content);
            JsonNode result = publish(owner, id, 1, visibility, content);
            if (visibility.equals("UNLISTED")) {
                token = token(result.get("share").get("url").asString());
            }
            Map<String, Object> draft = content("임시 " + name, "<p>임시본문 " + name + "</p>" + img(draftOnly));
            ok(200, owner.write("PUT", "/api/posts/" + id + "/draft", draftBody(2, draft)));
        } else {
            content.put("bodyHtml", "<p>임시본문 " + name + "</p>" + img(body) + img(draftOnly));
            id = create(owner, content);
        }
        if (trashed) {
            db.sql("UPDATE posts SET trashed_at = now() WHERE id = ?").param(id).update();
        }
        suspendPost(id, suspended);
        return new Made(id, published, visibility, trashed, suspended, token, body, cover, draftOnly);
    }

    private void check(Made post, boolean blogSuspended, String list, List<String> wrong) throws Exception {
        boolean open = !post.trashed() && !post.suspended() && !blogSuspended;
        boolean shown = open && post.published();
        boolean isPublic = shown && post.visibility().equals("PUBLIC");
        boolean isShared = shown && post.visibility().equals("UNLISTED");
        String where = post + " blogSuspended=" + blogSuspended + " ";

        var page = visit("/@writer/posts/" + post.id());
        expect(wrong, where + "글 주소", page.statusCode() == 200, isPublic);
        expect(wrong, where + "목록", list.contains("/@writer/posts/" + post.id() + "\""), isPublic);
        expect(wrong, where + "목록의 대표 이미지", list.contains(post.cover()), isPublic);
        expect(wrong, where + "목록의 임시 제목", list.contains("임시"), false);
        expect(wrong, where + "오픈그래프", text(page).contains("og:image\" content=")
                && text(page).contains(post.cover()), isPublic);
        expect(wrong, where + "임시저장 노출", text(page).contains("임시") || text(page).contains(post.draftOnly()),
                false);
        if (post.token() != null) {
            var shared = visit("/p/" + post.token());
            expect(wrong, where + "링크", shared.statusCode() == 200, isShared);
            expect(wrong, where + "링크의 임시저장", text(shared).contains("임시"), false);
            expect(wrong, where + "링크의 오픈그래프 이미지", text(shared).contains("og:image"), false);
            if (isShared) {
                for (String source : sources(text(shared))) {
                    expect(wrong, where + "링크 화면의 이미지", status(source) == 200, true);
                }
                assertThat(sources(text(shared))).hasSize(1);
            }
        }
        for (String key : List.of(post.body(), post.cover(), post.draftOnly())) {
            boolean inPublished = !key.equals(post.draftOnly());
            String which = key.equals(post.body()) ? "본문" : key.equals(post.cover()) ? "대표" : "임시";
            expect(wrong, where + which + " /i/", status("/i/" + key) == 200, isPublic && inPublished);
            // 토큰을 알아도(또는 예전에 받은 서명이어도) 지금 링크 공유가 아니면 안 된다.
            String stored = db.sql("SELECT share_token FROM posts WHERE id = ?").param(post.id())
                    .query((row, n) -> String.valueOf(row.getString(1))).single();
            String signature = signatures.sign("image", key, Long.toString(post.id()), stored);
            expect(wrong, where + which + " /i/ 서명", status("/i/" + key + "?p=" + post.id() + "&k=" + signature) == 200,
                    isShared && inPublished);
            // 틀린 서명, 예전 토큰의 서명, 서명 없는 글 번호는 어떤 상태에서도 안 된다.
            String old = signatures.sign("image", key, Long.toString(post.id()), "AAAAAAAAAAAAAAAAAAAAAA");
            for (String query : List.of("p=" + post.id() + "&k=" + old, "p=" + post.id(), "k=" + signature,
                    "p=" + (post.id() + 1) + "&k=" + signature)) {
                expect(wrong, where + which + " /i/ 틀린 서명", status("/i/" + key + "?" + query) == 200, false);
            }
            // 미리보기는 주인이 주소를 넘긴 것이다. 거둔 글은 안 되고, 종류를 넘어설 수 없다.
            String published = previews.issue(post.id(), false).token();
            expect(wrong, where + which + " 발행본 미리보기 이미지", status("/i/" + key + "?v=" + published) == 200,
                    shown && inPublished);
            String draft = previews.issue(post.id(), true).token();
            boolean inDraft = post.published() ? key.equals(post.draftOnly()) : true;
            expect(wrong, where + which + " 임시 미리보기 이미지", status("/i/" + key + "?v=" + draft) == 200,
                    open && inDraft);
        }
        expect(wrong, where + "발행본 미리보기",
                status("/preview/" + previews.issue(post.id(), false).token()) == 200, shown);
        expect(wrong, where + "임시 미리보기",
                status("/preview/" + previews.issue(post.id(), true).token()) == 200, open);
        expect(wrong, where + "없는 토큰", status("/p/" + UUID.randomUUID().toString().replace("-", "").substring(0, 22))
                == 200, false);
    }

    private static void expect(List<String> wrong, String what, boolean actual, boolean expected) {
        if (actual != expected) {
            wrong.add(what + " actual=" + actual);
        }
    }
}
