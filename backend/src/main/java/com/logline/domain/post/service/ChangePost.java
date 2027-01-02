package com.logline.domain.post.service;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.image.api.ImageUsage;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.enums.Visibility;
import com.logline.domain.post.repository.PostRepository;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.util.LockRetry;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/** 임시저장 버리기, 공개 범위, 링크, 휴지통. 모두 블로그를 잠근 뒤 글을 읽어 바꾼다. */
@Service
public class ChangePost {

    private final PostRepository posts;
    private final DeletePost deletion;
    private final ImageUsage images;
    private final BlogOwners owners;
    private final BlogLocks locks;
    private final LockRetry transactions;
    private final Clock clock;

    ChangePost(PostRepository posts, DeletePost deletion, ImageUsage images, BlogOwners owners, BlogLocks locks,
            LockRetry transactions, Clock clock) {
        this.posts = posts;
        this.deletion = deletion;
        this.images = images;
        this.owners = owners;
        this.locks = locks;
        this.transactions = transactions;
        this.clock = clock;
    }

    public void discardDraft(long memberId, long postId, long version) {
        locked(memberId, postId, post -> {
            post.discardDraft(version, now());
            posts.save(post);
            images.replaceDraft(post.blogId(), postId, List.of());
            return null;
        });
    }

    public Share changeVisibility(long memberId, long postId, String visibility) {
        Visibility target = SavePost.visibility(visibility);
        return locked(memberId, postId, post -> {
            post.changeVisibility(target, SavePost::newToken);
            posts.save(post);
            return Share.of(post);
        });
    }

    public Share renewShareLink(long memberId, long postId) {
        return locked(memberId, postId, post -> {
            post.renewShareLink(SavePost::newToken);
            posts.save(post);
            return Share.of(post);
        });
    }

    public void trash(long memberId, long postId) {
        locked(memberId, postId, post -> {
            post.trash(now());
            posts.save(post);
            return null;
        });
    }

    public void restore(long memberId, long postId) {
        locked(memberId, postId, post -> {
            post.restore();
            posts.save(post);
            return null;
        });
    }

    public void delete(long memberId, long postId) {
        locked(memberId, postId, post -> {
            deletion.delete(post);
            return null;
        });
    }

    private <T> T locked(long memberId, long postId, Function<Post, T> change) {
        long blogId = owners.idOfOwner(memberId).orElseThrow(() -> new RuleViolation(Rule.LOGIN_REQUIRED));
        return transactions.inTransaction(() -> {
            locks.lock(blogId);
            return change.apply(posts.find(blogId, postId)
                    .orElseThrow(() -> new RuleViolation(Rule.NOT_FOUND)));
        });
    }

    /** DB가 담는 정밀도. 처음 답과 다시 보낸 요청의 답이 같아야 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
