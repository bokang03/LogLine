package com.logline.domain.post.service;

import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.repository.PostRepository;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.security.PreviewTokens;
import java.time.Instant;
import org.springframework.stereotype.Service;

/** 미리보기 주소(설계 3.5). 휴지통과 게시 중단 글은 만들지 않는다. */
@Service
public class PreviewPost {

    public record Issued(String token, Instant expiresAt) {
        @Override
        public String toString() {
            return "Issued";
        }
    }

    private final PostRepository posts;
    private final BlogOwners owners;
    private final PreviewTokens tokens;

    PreviewPost(PostRepository posts, BlogOwners owners, PreviewTokens tokens) {
        this.posts = posts;
        this.owners = owners;
        this.tokens = tokens;
    }

    public Issued issue(long memberId, long postId, String source) {
        if (source == null) {
            throw RuleViolation.invalid("source", Reason.REQUIRED);
        }
        if (!source.equals("DRAFT") && !source.equals("PUBLISHED")) {
            throw RuleViolation.invalid("source", Reason.FORMAT);
        }
        boolean draft = source.equals("DRAFT");
        long blogId = owners.idOfOwner(memberId).orElseThrow(() -> new RuleViolation(Rule.LOGIN_REQUIRED));
        Post post = posts.find(blogId, postId).orElseThrow(() -> new RuleViolation(Rule.NOT_FOUND));
        if (post.trashedAt() != null || post.suspension() != null
                || !(draft ? post.hasDraft() : post.isPublished())) {
            throw new RuleViolation(Rule.PREVIEW_UNAVAILABLE);
        }
        PreviewTokens.Issued issued = tokens.issue(postId, draft);
        return new Issued(issued.token(), issued.expiresAt());
    }
}
