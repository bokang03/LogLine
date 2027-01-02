package com.logline.domain.post.service;

import com.logline.domain.image.api.ImageUsage;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.repository.PostRepository;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 영구 삭제의 세 단계(설계 5.7). 블로그를 잠근 트랜잭션 안에서 부른다. */
@Component
public class DeletePost {

    private final PostRepository posts;
    private final ImageUsage images;

    DeletePost(PostRepository posts, ImageUsage images) {
        this.posts = posts;
        this.images = images;
    }

    public void delete(Post post) {
        post.requirePurgeable();
        Set<Long> used = images.imagesOf(post.id());
        // 임시저장, 태그, 이미지 연결은 함께 지워진다.
        posts.delete(post.id());
        images.deleteUnused(post.blogId(), used);
    }
}
