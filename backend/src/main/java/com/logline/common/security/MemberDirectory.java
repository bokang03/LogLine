package com.logline.common.security;

import java.util.Optional;

/** 로그인 처리에 필요한 회원 조회. common은 컨텍스트를 부르지 않으므로 account가 구현한다. */
public interface MemberDirectory {

    Optional<Long> findMemberId(String provider, String subject);

    boolean exists(long memberId);
}
