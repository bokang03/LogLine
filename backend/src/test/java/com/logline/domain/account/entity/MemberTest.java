package com.logline.domain.account.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import org.junit.jupiter.api.Test;

class MemberTest {

    private static final SocialIdentity WHO = new SocialIdentity(SocialIdentity.Provider.KAKAO, "secret-subject");

    @Test
    void joiningRecordsThreeConsentsWithTheDocumentVersions() {
        Member member = Member.join(WHO, new Nickname(" 닉 "), true, true, true, "t1", "p1");

        assertThat(member.nickname().value()).isEqualTo("닉");
        assertThat(member.consents()).containsExactly(
                new Consent(Consent.Type.TERMS, "t1"),
                new Consent(Consent.Type.PRIVACY, "p1"),
                new Consent(Consent.Type.AGE_14, "t1"));
        assertThat(member.toString()).doesNotContain("secret-subject", "닉");
    }

    @Test
    void joiningNeedsAllThreeConsents() {
        for (boolean[] given : new boolean[][] {{false, true, true}, {true, false, true}, {true, true, false}}) {
            assertThatThrownBy(() -> Member.join(WHO, new Nickname("n"), given[0], given[1], given[2], "t", "p"))
                    .isInstanceOfSatisfying(RuleViolation.class,
                            violation -> assertThat(violation.rule()).isEqualTo(Rule.CONSENT_REQUIRED));
        }
    }

    @Test
    void nicknameIsOneToTwentyCharacters() {
        assertThat(new Nickname("😀".repeat(20)).value()).hasSize(40);
        for (String wrong : new String[] {null, "", "   ", "가".repeat(21), "a\u0000"}) {
            assertThatThrownBy(() -> new Nickname(wrong)).isInstanceOf(RuleViolation.class);
        }
    }
}
