package com.logline.domain.post.scheduler;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.repository.PostRepository;
import com.logline.domain.post.service.DeletePost;
import com.logline.global.util.LockRetry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 휴지통에 30일 넘게 있던 글을 매일 04:00(KST)에 영구 삭제한다(설계 5.7). 글마다 트랜잭션이 따로다. */
@Service
public class PurgeTrash {

    private static final Logger log = LoggerFactory.getLogger("com.logline.domain.post");
    private static final Duration KEEP = Duration.ofDays(30);
    private static final int BATCH = 100;

    private final PostRepository posts;
    private final DeletePost deletion;
    private final BlogLocks locks;
    private final LockRetry transactions;
    private final Clock clock;

    PurgeTrash(PostRepository posts, DeletePost deletion, BlogLocks locks, LockRetry transactions, Clock clock) {
        this.posts = posts;
        this.deletion = deletion;
        this.locks = locks;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** 지운 개수를 돌려준다. */
    @Scheduled(cron = "${logline.post.purge-cron:0 0 4 * * *}", zone = "Asia/Seoul")
    public int run() {
        Instant before = clock.instant().minus(KEEP);
        int deleted = 0;
        int failed = 0;
        long afterId = 0;
        try {
            List<PostRepository.Expired> expired = posts.trashedBefore(before, BATCH, afterId);
            while (!expired.isEmpty()) {
                for (PostRepository.Expired post : expired) {
                    try {
                        deleted += purge(post, before) ? 1 : 0;
                    } catch (RuntimeException e) {
                        // 한 글의 실패가 나머지를 막지 않는다. 다음 날 다시 한다.
                        failed++;
                        log.atWarn().addKeyValue("event", "trash_purge_post_failed")
                                .addKeyValue("postId", post.postId())
                                .addKeyValue("error", e.getClass().getSimpleName()).log("will try again");
                    }
                }
                afterId = expired.getLast().postId();
                expired = posts.trashedBefore(before, BATCH, afterId);
            }
        } catch (RuntimeException e) {
            failed++;
            log.atWarn().addKeyValue("event", "trash_purge_query_failed")
                    .addKeyValue("error", e.getClass().getSimpleName()).log("will try again");
        }
        if (failed > 0) {
            log.atError().addKeyValue("event", "trash_purge_failed").addKeyValue("alert", true)
                    .addKeyValue("failed", failed).log("trashed posts could not be deleted");
        }
        return deleted;
    }

    /** 잠근 뒤에도 아직 휴지통에 30일 넘게 있을 때만 지운다. 그 사이 복원한 글은 지우지 않는다. */
    private boolean purge(PostRepository.Expired expired, Instant before) {
        return transactions.inTransaction(() -> {
            locks.lock(expired.blogId());
            Post post = posts.find(expired.blogId(), expired.postId()).orElse(null);
            if (post == null || post.trashedAt() == null || !post.trashedAt().isBefore(before)) {
                return false;
            }
            deletion.delete(post);
            return true;
        });
    }
}
