package com.logline.domain.blog.api;

import com.logline.global.exception.rule.FieldCheck;

/** 가입할 때 블로그를 만든다. 호출한 쪽의 트랜잭션에 참여한다. */
public interface BlogOpening {

    /** 주소와 이름의 형식. 이름을 비우면 기본 이름을 쓰므로 검사하지 않는다. */
    void check(FieldCheck fields, String handle, String blogName);

    /** 서비스가 쓰는 주소면 HANDLE_RESERVED. */
    void checkAllowed(String handle);

    /** 쓰고 있거나 탈퇴한 주소면 HANDLE_TAKEN. */
    void open(long ownerId, String handle, String blogName, String ownerNickname);
}
