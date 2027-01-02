package com.logline.domain.account.entity;

/** 어느 제공자의 누구인지. 식별자는 로그와 응답에 남기지 않는다. */
public record SocialIdentity(Provider provider, String subject) {

    public enum Provider {
        KAKAO, GOOGLE,
        /** 개발 PC의 시험 로그인 */
        LOCAL
    }

    public SocialIdentity {
        if (provider == null || subject == null || subject.isEmpty() || subject.length() > 255) {
            throw new IllegalArgumentException("invalid social identity");
        }
    }

    @Override
    public String toString() {
        return "SocialIdentity[" + provider + "]";
    }
}
