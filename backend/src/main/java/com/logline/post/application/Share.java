package com.logline.post.application;

import com.logline.post.domain.Post;

/** 공개 범위. token은 링크 공유일 때만 있다. 주소는 presentation이 만든다. */
public record Share(long postId, String visibility, boolean published, String token) {

    static Share of(Post post) {
        return of(post.id(), post);
    }

    static Share of(long postId, Post post) {
        return new Share(postId, post.visibility().name(), post.isPublished(),
                post.shareToken() == null ? null : post.shareToken().value());
    }

    @Override
    public String toString() {
        return "Share[" + visibility + "]";
    }
}
