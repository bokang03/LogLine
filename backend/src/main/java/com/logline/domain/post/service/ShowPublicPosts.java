package com.logline.domain.post.service;

import com.logline.domain.post.api.PublicPosts;
import com.logline.domain.post.entity.StoredBody;
import com.logline.domain.post.entity.Tags;
import com.logline.domain.post.repository.PostDetails;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.global.exception.rule.RuleViolation;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Service;

@Service
class ShowPublicPosts implements PublicPosts {

    private final PostDetails details;
    private final ShownBodies bodies;
    private final BodySanitizer sanitizer;

    ShowPublicPosts(PostDetails details, ShownBodies bodies, BodySanitizer sanitizer) {
        this.details = details;
        this.bodies = bodies;
        this.sanitizer = sanitizer;
    }

    @Override
    public Optional<String> publishedBody(long blogId, long postId, UnaryOperator<String> imageQuery) {
        return details.publishedBody(blogId, postId).flatMap(stored -> shown(stored, imageQuery));
    }

    @Override
    public Optional<String> draftBody(long blogId, long postId, UnaryOperator<String> imageQuery) {
        return details.find(blogId, postId)
                .filter(detail -> detail.post().hasDraft())
                .flatMap(detail -> shown(detail.body(), imageQuery));
    }

    private Optional<String> shown(StoredBody stored, UnaryOperator<String> imageQuery) {
        return bodies.of(stored).map(body -> sanitizer.withImageQuery(body, imageQuery));
    }

    @Override
    public Optional<String> tagKey(String tag) {
        try {
            return Optional.of(Tags.of(List.of(tag)).list().getFirst().key());
        } catch (RuleViolation e) {
            return Optional.empty();
        }
    }
}
