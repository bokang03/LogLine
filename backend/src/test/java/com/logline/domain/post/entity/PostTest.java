package com.logline.domain.post.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.domain.post.enums.PostMode;
import com.logline.domain.post.enums.Visibility;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** U1, U2, U4. Spring과 DB 없이 돈다. */
class PostTest {

    private static final Instant NOW = Instant.parse("2027-01-02T03:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(3600);
    private static final Supplier<ShareToken> TOKEN = () -> new ShareToken("A".repeat(22));
    private static final Supplier<ShareToken> NEXT = () -> new ShareToken("B".repeat(22));

    private static Content content(String title) {
        return new Content(PostMode.RICH, Title.of(title), new SanitizedBody("<p>a</p>", 1), "a", "a",
                Tags.of(List.of()), null, null, List.of());
    }

    private static Post post(Visibility visibility, boolean published, boolean trashed, boolean suspended) {
        return new Post(new Post.State(1, 2, visibility, visibility == Visibility.UNLISTED ? TOKEN.get() : null,
                published ? NOW : null, published ? NOW : null, NOW, !published, null, 3, trashed ? NOW : null,
                suspended ? new Suspension(NOW, "열 글자가 넘는 중단 사유") : null, NOW, NOW));
    }

    private static List<Object> state(Post post) {
        return java.util.Arrays.asList(post.visibility(), post.shareToken(), post.publishedAt(), post.savedAt(),
                post.hasDraft(), post.lastPublishKey(), post.version(), post.trashedAt(), post.suspension(),
                post.updatedAt(), post.newDraft(), post.newPublication(), post.draftDropped());
    }

    private static Rule ruleOf(Post post, Consumer<Post> call) {
        try {
            call.accept(post);
            return null;
        } catch (RuleViolation e) {
            return e.rule();
        }
    }

    /** 발행, 임시저장, 공개 범위, 휴지통, 중단의 모든 조합. 거절한 호출은 아무것도 바꾸지 않는다. */
    @Test
    void everyStateAcceptsOnlyItsTransitions() {
        for (boolean published : new boolean[] {false, true}) {
            for (Visibility visibility : published ? Visibility.values() : new Visibility[] {Visibility.PRIVATE}) {
                for (boolean trashed : new boolean[] {false, true}) {
                    for (boolean suspended : new boolean[] {false, true}) {
                        check(visibility, published, trashed, suspended);
                    }
                }
            }
        }
    }

    private static void check(Visibility visibility, boolean published, boolean trashed, boolean suspended) {
        Map<String, Consumer<Post>> calls = new java.util.LinkedHashMap<>();
        Map<String, Rule> expected = new java.util.LinkedHashMap<>();
        Rule trashRule = trashed ? Rule.POST_TRASHED : null;
        calls.put("saveDraft", p -> p.saveDraft(3, content("t"), LATER));
        expected.put("saveDraft", trashRule);
        calls.put("discardDraft", p -> p.discardDraft(3, LATER));
        expected.put("discardDraft", trashed ? Rule.POST_TRASHED : published ? null : Rule.NOT_PUBLISHED);
        for (Visibility target : Visibility.values()) {
            boolean blocked = suspended && target != visibility && target != Visibility.PRIVATE;
            calls.put("publish " + target,
                    p -> p.publish(3, UUID.randomUUID(), content("t"), target, LATER, NEXT));
            expected.put("publish " + target, trashed ? Rule.POST_TRASHED : blocked ? Rule.SHARING_BLOCKED : null);
            calls.put("visibility " + target, p -> p.changeVisibility(target, NEXT));
            expected.put("visibility " + target, trashed ? Rule.POST_TRASHED
                    : !published ? Rule.NOT_PUBLISHED : blocked ? Rule.SHARING_BLOCKED : null);
        }
        calls.put("renew", p -> p.renewShareLink(NEXT));
        expected.put("renew", trashed ? Rule.POST_TRASHED : suspended ? Rule.SHARING_BLOCKED
                : visibility == Visibility.UNLISTED ? null : Rule.NOT_UNLISTED);
        calls.put("purge", Post::requirePurgeable);
        expected.put("purge", trashed ? null : Rule.NOT_IN_TRASH);

        String at = visibility + " published=" + published + " trashed=" + trashed + " suspended=" + suspended;
        calls.forEach((name, call) -> {
            Post post = post(visibility, published, trashed, suspended);
            List<Object> before = state(post);
            Rule rule = ruleOf(post, call);
            assertThat(rule).as(at + " " + name).isEqualTo(expected.get(name));
            if (rule != null) {
                assertThat(state(post)).as(at + " " + name).isEqualTo(before);
            } else {
                // 링크 공유일 때만 토큰이 있다.
                assertThat(post.shareToken() != null).as(at + " " + name)
                        .isEqualTo(post.visibility() == Visibility.UNLISTED);
                assertThat(post.suspension() != null).isEqualTo(suspended);
            }
        });
    }

    @Test
    void trashKeepsWhatItWasAndSuspensionIsSeparate() {
        Post post = post(Visibility.UNLISTED, true, false, false);
        post.trash(NOW);
        post.trash(LATER);
        assertThat(post.trashedAt()).isEqualTo(NOW);
        post.suspend(LATER, "열 글자가 넘는 중단 사유");
        post.restore();
        post.restore();
        assertThat(post.trashedAt()).isNull();
        assertThat(post.visibility()).isEqualTo(Visibility.UNLISTED);
        assertThat(post.suspension()).isNotNull();
        post.liftSuspension();
        assertThat(post.suspension()).isNull();
    }

    /** U2. 같은 발행 키, 옛 버전, 발행일. */
    @Test
    void publishKeyVersionAndPublishedAt() {
        Post post = Post.create(2, content(""), NOW);
        UUID key = UUID.randomUUID();
        assertThat(post.version()).isEqualTo(1);
        assertThat(ruleOf(post, p -> p.publish(1, key, content(""), Visibility.PUBLIC, NOW, TOKEN)))
                .isEqualTo(Rule.INVALID_INPUT);

        assertThat(post.publish(1, key, content("t"), Visibility.PUBLIC, NOW, TOKEN)).isTrue();
        assertThat(post.publish(1, key, content("t"), Visibility.PRIVATE, LATER, TOKEN)).isFalse();
        assertThat(post.version()).isEqualTo(2);
        assertThat(post.visibility()).isEqualTo(Visibility.PUBLIC);

        assertThatThrownBy(() -> post.saveDraft(1, content("t"), LATER))
                .isInstanceOfSatisfying(RuleViolation.class, e -> {
                    assertThat(e.rule()).isEqualTo(Rule.EDIT_CONFLICT);
                    assertThat(e.details()).containsEntry("latestVersion", 2L)
                            .containsEntry("savedAt", NOW.toString());
                });

        assertThat(post.publish(2, UUID.randomUUID(), content("t"), Visibility.PRIVATE, LATER, TOKEN)).isTrue();
        assertThat(post.publishedAt()).isEqualTo(NOW);
        assertThat(post.editedAt()).isEqualTo(LATER);
    }

    private static void assertInvalid(String field, Reason reason, Runnable make) {
        assertThatThrownBy(make::run).isInstanceOfSatisfying(RuleViolation.class, e ->
                assertThat(e.fields()).singleElement().satisfies(f -> {
                    assertThat(f.name()).isEqualTo(field);
                    assertThat(f.reason()).isEqualTo(reason);
                }));
    }

    /** U4, E11. 길이는 코드 포인트로 세고, 글자는 NFC로 바꾸고 제어 문자를 지운다. */
    @Test
    void valueBoundaries() {
        assertThat(Title.of("😀".repeat(100)).value()).hasSize(200);
        assertInvalid("title", Reason.TOO_LONG, () -> Title.of("😀".repeat(101)));
        assertThat(Title.of("  \u1112\u1161\u11ab \u0000\n\ud800끝 \udc00 ").value()).isEqualTo("한 끝");
        assertThat(Title.of(null).isEmpty()).isTrue();

        assertThat(Tags.of(List.of("#여행", "##Java ", "java", "a".repeat(20))).names())
                .containsExactly("여행", "Java", "a".repeat(20));
        assertThat(Tags.of(List.of("Ab")).searchText()).isEqualTo("\nab\n");
        List<String> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add("t" + i);
        }
        assertThat(Tags.of(ten).names()).hasSize(10);
        ten.add("T0");
        assertThat(Tags.of(ten).names()).hasSize(10);
        ten.add("eleven");
        assertInvalid("tags", Reason.TOO_MANY, () -> Tags.of(ten));
        assertInvalid("tags", Reason.TOO_LONG, () -> Tags.of(List.of("a".repeat(21))));
        assertInvalid("tags", Reason.TOO_SHORT, () -> Tags.of(List.of(" # \u0000")));

        // NOW는 KST 2027-01-02 12:00이다. UTC로는 1일인데 KST로는 2일인 시각도 본다.
        Instant early = Instant.parse("2027-01-01T15:00:00Z");
        assertThat(EventDate.of("2027-01-02", early).value()).hasToString("2027-01-02");
        assertInvalid("eventDate", Reason.RANGE, () -> EventDate.of("2027-01-02", early.minusSeconds(1)));
        assertInvalid("eventDate", Reason.RANGE, () -> EventDate.of("2027-01-03", NOW));
        assertThat(EventDate.of("1900-01-01", NOW)).isNotNull();
        assertInvalid("eventDate", Reason.RANGE, () -> EventDate.of("1899-12-31", NOW));
        for (String wrong : List.of("2027-02-30", "2027-1-2", "+12027-01-01", "어제")) {
            assertInvalid("eventDate", Reason.FORMAT, () -> EventDate.of(wrong, NOW));
        }
        assertThat(EventDate.of("", NOW)).isNull();

        assertThatThrownBy(() -> new ShareToken("short")).isInstanceOf(IllegalArgumentException.class);
    }

    /** N8. 지정한 대표 이미지, 없으면 첫 이미지. 본문에 없는 대표 이미지도 쓰는 것이다. */
    @Test
    void coverImage() {
        Content none = content("t");
        Content chosen = new Content(PostMode.RICH, none.title(), none.body(), "", "", none.tags(), null, "c",
                List.of("a", "b"));
        Content first = new Content(PostMode.RICH, none.title(), none.body(), "", "", none.tags(), null, null,
                List.of("a", "b"));

        assertThat(none.effectiveCoverKey()).isNull();
        assertThat(chosen.effectiveCoverKey()).isEqualTo("c");
        assertThat(chosen.usedImageKeys()).containsExactly("a", "b", "c");
        assertThat(first.effectiveCoverKey()).isEqualTo("a");
        assertThat(first.usedImageKeys()).containsExactly("a", "b");
    }
}
