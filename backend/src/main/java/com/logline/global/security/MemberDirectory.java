package com.logline.global.security;

import java.util.Optional;

/** 로그인 처리에 필요한 회원 조회. global은 컨텍스트를 부르지 않으므로 account가 구현한다. */
public interface MemberDirectory {

    /** 가입한 사람이면 회원인 세션 사용자. */
    Optional<SessionUser> findMember(String provider, String subject);

    boolean exists(long memberId);
}
