package com.logline.global.security;

import java.io.Serializable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 세션에 두는 사용자. 회원이면 회원 번호와 블로그 주소만, 가입 전이면 제공자와 식별자만 가진다.
 * 식별자는 가입을 마칠 때까지 세션에만 있다(설계 3.3).
 */
public record SessionUser(Long memberId, String handle, String provider, String subject) implements Serializable {

    public static SessionUser member(long memberId, String handle) {
        return new SessionUser(memberId, handle, null, null);
    }

    public static SessionUser signingUp(String provider, String subject) {
        return new SessionUser(null, null, provider, subject);
    }

    public boolean isMember() {
        return memberId != null;
    }

    /** 로그인하지 않았으면 null. */
    public static SessionUser current() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof SessionUser user ? user : null;
    }

    /** 로그에 식별자와 번호가 남지 않게 한다. */
    @Override
    public String toString() {
        return isMember() ? "SessionUser[member]" : "SessionUser[signup]";
    }
}
