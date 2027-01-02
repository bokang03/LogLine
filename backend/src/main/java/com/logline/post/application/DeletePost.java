package com.logline.post.application;

import com.logline.image.api.ImageUsage;
import com.logline.post.domain.Post;
import com.logline.post.domain.PostRepository;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 영구 삭제의 세 단계(설계 5.7). 블로그를 잠근 트랜잭션 안에서 부른다. */
@Component
class DeletePost {

    private final PostRepository posts;
    private final ImageUsage images;

    DeletePost(PostRepository posts, ImageUsage images) {
        this.posts = posts;
        this.images = images;
    }

    void delete(Post post) {
        post.requirePurgeable();
        Set<Long> used = images.imagesOf(post.id());
        // 임시저장, 태그, 이미지 연결은 함께 지워진다.
        posts.delete(post.id());
        images.deleteUnused(post.blogId(), used);
    }
}
