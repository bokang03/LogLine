package com.logline.domain.blog.api;

/** 한 블로그의 내용을 바꾸는 트랜잭션은 모두 먼저 잠근다(설계 1.8). */
public interface BlogLocks {

    void lock(long blogId);
}
