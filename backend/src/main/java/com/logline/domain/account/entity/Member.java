package com.logline.domain.account.entity;

import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.util.List;

/** 회원과 동의 내역. 필수 동의 없이는 만들 수 없다. */
public record Member(SocialIdentity identity, Nickname nickname, List<Consent> consents) {

    public Member {
        consents = List.copyOf(consents);
    }

    public static Member join(SocialIdentity identity, Nickname nickname, boolean terms, boolean privacy,
            boolean age14, String termsVersion, String privacyVersion) {
        if (!(terms && privacy && age14)) {
            throw new RuleViolation(Rule.CONSENT_REQUIRED);
        }
        // 만 14세 확인은 약관에 적은 가입 조건이므로 약관의 버전을 남긴다.
        return new Member(identity, nickname, List.of(
                new Consent(Consent.Type.TERMS, termsVersion),
                new Consent(Consent.Type.PRIVACY, privacyVersion),
                new Consent(Consent.Type.AGE_14, termsVersion)));
    }
}
