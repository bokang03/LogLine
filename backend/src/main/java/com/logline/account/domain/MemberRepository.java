package com.logline.account.domain;

import java.util.Optional;

public interface MemberRepository {

    /** 회원과 동의를 저장하고 회원 번호를 돌려준다. 이미 가입한 사람이면 ALREADY_MEMBER. */
    long add(Member member);

    Optional<Long> findId(SocialIdentity identity);

    boolean exists(long memberId);
}
