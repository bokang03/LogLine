package com.logline.domain.post.scheduler;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.post.entity.SanitizedPost;
import com.logline.domain.post.repository.StaleBodies;
import com.logline.domain.post.repository.StaleBodies.StaleBody;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.util.LockRetry;
import java.util.List;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 옛 규칙의 발행본과 임시저장을 100개씩 다시 정화해 저장한다(설계 4.2). */
@Service
public class ResanitizeBodies {

    private static final Logger log = LoggerFactory.getLogger(ResanitizeBodies.class);
    private static final int BATCH = 100;

    private final BodySanitizer sanitizer;
    private final StaleBodies bodies;
    private final BlogLocks blogs;
    private final LockRetry transactions;
    private final SanitizeFailures failures;

    ResanitizeBodies(BodySanitizer sanitizer, StaleBodies bodies, BlogLocks blogs, LockRetry transactions,
            SanitizeFailures failures) {
        this.sanitizer = sanitizer;
        this.bodies = bodies;
        this.blogs = blogs;
        this.transactions = transactions;
        this.failures = failures;
    }

    /** 저장한 개수를 돌려준다. */
    @Scheduled(fixedDelayString = "${logline.post.resanitize-interval:10s}",
            initialDelayString = "${logline.post.resanitize-interval:10s}")
    public int run() {
        int version = sanitizer.version();
        // 한쪽 조회가 실패해도 다른 쪽은 처리한다.
        return each(read("published", () -> bodies.published(version, failures.recent(), BATCH)),
                        bodies::replacePublished)
                + each(read("draft", () -> bodies.drafts(version, failures.recent(), BATCH)),
                        (read, result) -> bodies.replaceDraft(read, result.body()));
    }

    private static List<StaleBody> read(String target, Supplier<List<StaleBody>> query) {
        try {
            return query.get();
        } catch (RuntimeException e) {
            log.atWarn().addKeyValue("event", "resanitize_query_failed").addKeyValue("target", target)
                    .addKeyValue("error", e.getClass().getSimpleName()).log("will try again");
            return List.of();
        }
    }

    private int each(List<StaleBody> stale, BiPredicate<StaleBody, SanitizedPost> replace) {
        int saved = 0;
        for (StaleBody body : stale) {
            try {
                // 정화는 트랜잭션 밖에서 하고, 잠근 뒤에는 읽은 본문이 그대로일 때만 바꾼다.
                SanitizedPost result = sanitizer.resanitize(body.html());
                boolean replaced = transactions.inTransaction(() -> {
                    blogs.lock(body.blogId());
                    return replace.test(body, result);
                });
                saved += replaced ? 1 : 0;
            } catch (RuleViolation e) {
                if (e.rule() != Rule.BUSY) {
                    failures.add(body.postId(), body.html().length());
                }
            } catch (RuntimeException e) {
                // 잠금이나 연결의 일시 실패. 다음 번에 다시 한다. 예외 글에는 본문이 섞일 수 있어 남기지 않는다.
                log.atWarn().addKeyValue("event", "resanitize_retry_later").addKeyValue("postId", body.postId())
                        .addKeyValue("error", e.getClass().getSimpleName()).log("will try again");
            }
        }
        return saved;
    }
}
