package com.logline.domain.post.repository;

import com.logline.domain.post.entity.Post;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** posts, post_drafts, post_tags. 쓰기는 블로그를 잠근 트랜잭션 안에서 부른다(설계 1.8). */
public interface PostRepository {

    record Expired(long postId, long blogId) {
    }

    /** 이 블로그의 글. 남의 글은 비어 있다. */
    Optional<Post> find(long blogId, long postId);

    Optional<Post> findByClientKey(long blogId, UUID clientKey);

    /** 새 글의 번호를 돌려준다. */
    long insert(Post post, UUID clientKey);

    void save(Post post);

    void delete(long postId);

    List<Expired> trashedBefore(Instant time, int limit, long afterId);
}
