package com.logline.domain.post.service;

import com.logline.domain.post.entity.Post;

/** 공개 범위. token은 링크 공유일 때만 있다. 주소는 controller가 만든다. */
public record Share(long postId, String visibility, boolean published, String token) {

    static Share of(Post post) {
        return of(post.id(), post);
    }

    static Share of(long postId, Post post) {
        // 휴지통의 글은 주소를 주지 않는다. 복원하면 같은 토큰으로 다시 열린다.
        return new Share(postId, post.visibility().name(), post.isPublished() && post.trashedAt() == null,
                post.shareToken() == null ? null : post.shareToken().value());
    }

    @Override
    public String toString() {
        return "Share[" + visibility + "]";
    }
}
