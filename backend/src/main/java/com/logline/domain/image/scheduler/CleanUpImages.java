package com.logline.domain.image.scheduler;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.service.Alerts;
import com.logline.global.util.LockRetry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 매시간 쓰이지 않는 이미지와 올리다 만 이미지를 지운다(설계 5.3). */
@Service
public class CleanUpImages {

    static final Duration UNUSED_FOR = Duration.ofHours(24);
    static final Duration PENDING_FOR = Duration.ofHours(1);

    private final ImageRepository images;
    private final BlogLocks locks;
    private final LockRetry retry;
    private final Clock clock;

    CleanUpImages(ImageRepository images, BlogLocks locks, LockRetry retry, Clock clock) {
        this.images = images;
        this.locks = locks;
        this.retry = retry;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${logline.image.cleanup-interval:1h}",
            initialDelayString = "${logline.image.cleanup-initial-delay:1m}")
    public void removeUnused() {
        Instant now = clock.instant();
        List<Long> blogs;
        try {
            blogs = images.blogsWithRemovable(now.minus(UNUSED_FOR), now.minus(PENDING_FOR));
        } catch (RuntimeException e) {
            Alerts.alert("image_cleanup_failed", "could not find unused images", e);
            return;
        }
        for (long blogId : blogs) {
            try {
                removeOf(blogId);
            } catch (RuntimeException e) {
                // 한 블로그의 실패가 나머지를 막지 않는다. 다음 시간에 다시 한다.
                Alerts.alert("image_cleanup_failed", "could not remove unused images", e);
            }
        }
    }

    /** 블로그를 먼저 잠그므로 그 순간 저장되는 글의 이미지는 지우지 않는다. */
    public int removeOf(long blogId) {
        Instant now = clock.instant();
        return retry.inTransaction(() -> {
            locks.lock(blogId);
            return images.deleteRemovable(blogId, now.minus(UNUSED_FOR), now.minus(PENDING_FOR));
        });
    }
}
