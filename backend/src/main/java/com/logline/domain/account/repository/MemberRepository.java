package com.logline.domain.account.repository;

import com.logline.domain.account.entity.Member;
import com.logline.domain.account.entity.SocialIdentity;
import java.util.Optional;

public interface MemberRepository {

    /** 회원과 동의를 저장하고 회원 번호를 돌려준다. 이미 가입한 사람이면 ALREADY_MEMBER. */
    long add(Member member);

    /** 가입한 회원의 번호와 블로그 주소. */
    record Found(long id, String handle) {
    }

    Optional<Found> find(SocialIdentity identity);

    boolean exists(long memberId);
}
