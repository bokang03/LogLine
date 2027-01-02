package com.logline.domain.blog.repository;

import com.logline.domain.blog.entity.Blog;
import com.logline.domain.blog.entity.BlogName;
import com.logline.domain.blog.entity.Handle;
import java.util.Optional;

public interface BlogRepository {

    /** 주소가 이미 있으면 HANDLE_TAKEN. */
    void insert(long ownerId, Handle handle, BlogName name);

    /** 탈퇴한 사람이 쓰던 주소인지. */
    boolean retired(Handle handle);

    Optional<Long> idOfOwner(long ownerId);

    /** 이 블로그를 바꾸는 트랜잭션을 한 줄로 세운다. */
    void lock(long blogId);

    Optional<Blog> find(long blogId);

    /** 이름, 소개, 테마를 저장한다. */
    void save(Blog blog);
}
