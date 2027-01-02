package com.logline.domain.blog.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.domain.blog.enums.Theme;
import com.logline.global.exception.rule.RuleViolation;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** U5(Blog)와 블로그의 값 객체. */
class BlogTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private static Blog blog() {
        return new Blog(1, new Handle("writer"), new BlogName("이름"), new Intro(""), Theme.BASIC, null, null, null);
    }

    @Test
    void releasingClearsBothSuspensions() {
        Blog blog = blog();
        blog.suspendProfile(NOW, "소개가 규칙을 어겼어요.");
        blog.suspend(NOW.plusSeconds(60), "글이 규칙을 반복해서 어겼어요.");
        assertThat(blog.profileSuspendedAt()).isEqualTo(NOW);
        assertThat(blog.suspendedAt()).isEqualTo(NOW.plusSeconds(60));

        blog.release();

        assertThat(blog.profileSuspendedAt()).isNull();
        assertThat(blog.suspendedAt()).isNull();
        assertThat(blog.suspensionReason()).isNull();
    }

    @Test
    void suspendingAgainKeepsTheFirstTimeAndTheOwnerCanStillEdit() {
        Blog blog = blog();
        blog.suspend(NOW, "처음 적은 중단 사유예요.");
        blog.suspend(NOW.plusSeconds(60), "다시 적은 중단 사유예요.");
        blog.change(new BlogName("고침"), new Intro("소개"), Theme.NIGHT);

        assertThat(blog.suspendedAt()).isEqualTo(NOW);
        assertThat(blog.suspensionReason()).isEqualTo("다시 적은 중단 사유예요.");
        assertThat(blog.name().value()).isEqualTo("고침");
        assertThatThrownBy(() -> blog.suspend(NOW, "짧음")).isInstanceOf(RuleViolation.class);
    }

    @Test
    void valuesRejectWrongInput() {
        for (String handle : new String[] {null, "", "ab", "a".repeat(21), "Upper", "with-dash", "한글아이디"}) {
            assertThatThrownBy(() -> new Handle(handle)).as(String.valueOf(handle)).isInstanceOf(RuleViolation.class);
        }
        assertThat(new Handle("a_1").value()).isEqualTo("a_1");
        assertThat(new Handle("reports").reserved()).isTrue();
        assertThat(new BlogName("  이름  ").value()).isEqualTo("이름");
        for (String name : new String[] {null, " ", "가".repeat(51), "두\n줄", "\uD800"}) {
            assertThatThrownBy(() -> new BlogName(name)).isInstanceOf(RuleViolation.class);
        }
        assertThat(new Intro("").value()).isEmpty();
        assertThatThrownBy(() -> new Intro(null)).isInstanceOf(RuleViolation.class);
        assertThatThrownBy(() -> new Intro("가".repeat(301))).isInstanceOf(RuleViolation.class);
        assertThatThrownBy(() -> Theme.of("basic")).isInstanceOf(RuleViolation.class);
    }
}
