package com.logline.domain.post.scheduler;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 정화하지 못한 본문의 기록과 알림(설계 6.2). 글마다 기록하되 운영자 알림은 1시간에 한 번, 건수와 예시
 * 글 번호로 묶는다. 저장한 글의 실패와 저장 거부는 따로 센다. 로그에는 글 번호와 크기만 남긴다.
 *
 * <p>다시 정화하지 못한 글은 한 시간 동안 배경 작업이 건너뛴다. 서버를 다시 켜면(규칙을 고친 뒤) 바로
 * 다시 한다.
 */
@Component
public class SanitizeFailures {

    private static final Logger log = LoggerFactory.getLogger("com.logline.domain.post");
    private static final Duration QUIET = Duration.ofHours(1);

    private final Map<Long, Instant> failed = new ConcurrentHashMap<>();
    private final Bundle stored = new Bundle("sanitize_failed", "some stored bodies failed to sanitize again");
    private final Bundle refused = new Bundle("sanitize_rejected", "some saves were refused by the sanitizer");
    private final Clock clock;

    SanitizeFailures(Clock clock) {
        this.clock = clock;
    }

    List<Long> recent() {
        Instant old = clock.instant().minus(QUIET);
        failed.values().removeIf(at -> at.isBefore(old));
        return List.copyOf(failed.keySet());
    }

    /** 저장해 둔 본문을 다시 정화하지 못했다. 같은 글은 한 시간에 한 번만 센다. */
    public void add(long postId, int inputLength) {
        recent();
        if (failed.putIfAbsent(postId, clock.instant()) == null) {
            record("sanitize_failed_post", postId, inputLength, "stored body could not be sanitized again");
            stored.count(postId);
        }
    }

    /** 사용자의 저장을 거부했다. 새 글이면 postId는 null이다. 사용자가 일으키므로 건마다 알리지 않는다. */
    public void rejected(Long postId, int inputLength) {
        record("sanitize_rejected_post", postId, inputLength, "body was refused while saving");
        refused.count(postId);
    }

    /** 한 시간 안에 모인 건수는 그 시간이 지나면 알린다. */
    @Scheduled(fixedDelayString = "${logline.post.alert-flush-interval:1m}",
            initialDelayString = "${logline.post.alert-flush-interval:1m}")
    void flush() {
        stored.flush();
        refused.flush();
    }

    private static void record(String event, Long postId, int inputLength, String message) {
        log.atWarn().addKeyValue("event", event).addKeyValue("postId", postId)
                .addKeyValue("length", inputLength).log(message);
    }

    private final class Bundle {
        private final String event;
        private final String message;
        private int pending;
        private Long example;
        private Instant alerted;

        private Bundle(String event, String message) {
            this.event = event;
            this.message = message;
        }

        synchronized void count(Long postId) {
            pending++;
            if (postId != null) {
                example = postId;
            }
            flush();
        }

        synchronized void flush() {
            Instant now = clock.instant();
            if (pending == 0 || (alerted != null && now.isBefore(alerted.plus(QUIET)))) {
                return;
            }
            // alert=true인 ERROR 로그가 운영자 알림이다(설계 6장).
            log.atError().addKeyValue("event", event).addKeyValue("alert", true)
                    .addKeyValue("count", pending).addKeyValue("examplePostId", example).log(message);
            alerted = now;
            pending = 0;
            example = null;
        }
    }
}
