package com.logline.post.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 다시 정화하지 못한 글. 한 시간 동안은 배경 작업이 건너뛰고 알림도 다시 남기지 않는다.
 * 서버를 다시 켜면(규칙을 고친 뒤) 바로 다시 한다. 로그에는 글 번호와 크기만 남긴다.
 */
@Component
class SanitizeFailures {

    private static final Logger log = LoggerFactory.getLogger("com.logline.post");
    private static final Duration QUIET = Duration.ofHours(1);

    private final Map<Long, Instant> failed = new ConcurrentHashMap<>();
    private final Clock clock;

    SanitizeFailures(Clock clock) {
        this.clock = clock;
    }

    List<Long> recent() {
        Instant old = clock.instant().minus(QUIET);
        failed.values().removeIf(at -> at.isBefore(old));
        return List.copyOf(failed.keySet());
    }

    void add(long postId, int inputLength) {
        recent();
        // alert=true인 ERROR 로그가 운영자 알림이다(설계 6장).
        if (failed.putIfAbsent(postId, clock.instant()) == null) {
            log.atError().addKeyValue("event", "sanitize_failed").addKeyValue("alert", true)
                    .addKeyValue("postId", postId).addKeyValue("length", inputLength)
                    .log("stored body could not be sanitized again");
        }
    }
}
