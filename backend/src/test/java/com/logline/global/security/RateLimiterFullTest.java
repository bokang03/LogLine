package com.logline.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 표가 가득 찬 것은 1분에 한 번만 남기고 운영자 알림으로 만들지 않는다. */
@ExtendWith(OutputCaptureExtension.class)
class RateLimiterFullTest {

    @Test
    void aFullTableIsNotedOnceAMinute(CapturedOutput output) {
        AtomicLong now = new AtomicLong(1_000_000);
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return Instant.ofEpochMilli(now.get());
            }
        };
        RateLimiter limiter = new RateLimiter(5, java.time.Duration.ofMinutes(10), 2, clock);
        limiter.tryAcquire("a");
        limiter.tryAcquire("b");
        assertThat(output.getOut()).doesNotContain("counted together");
        limiter.tryAcquire("c");
        limiter.tryAcquire("d");
        assertThat(output.getOut()).containsOnlyOnce("counted together").doesNotContain("alert");
        now.addAndGet(60_000);
        limiter.tryAcquire("e");
        assertThat(output.getOut().split("counted together", -1)).hasSize(3);
    }
}
