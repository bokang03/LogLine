package com.logline.domain.blog.api;

import java.util.Optional;

/** 회원의 블로그 번호. 다른 컨텍스트가 자기 자료를 블로그에 매달 때 쓴다. */
public interface BlogOwners {

    Optional<Long> idOfOwner(long memberId);
}
