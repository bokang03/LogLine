package com.logline.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class LimitsTest {

    @Test
    void rateLimiterKeepsABoundedNumberOfAddresses() {
        RateLimiter limiter = new RateLimiter(2, 3, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire("address-" + i);
        }
        assertThat(limiter.size()).isEqualTo(3);
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isZero();
        assertThat(limiter.tryAcquire("a")).isEqualTo(60);
    }

    @Test
    void tenLoginFailuresWithinFiveMinutesAlertOnce() {
        SocialLoginHandlers handlers = new SocialLoginHandlers(null, null);
        Instant start = Instant.parse("2027-01-01T00:00:00Z");
        // 20초 간격 9번은 알리지 않고 10번째에 한 번 알린다.
        for (int i = 0; i < 9; i++) {
            assertThat(handlers.countFailure(start.plusSeconds(20 * i))).isFalse();
        }
        assertThat(handlers.countFailure(start.plusSeconds(180))).isTrue();
        assertThat(handlers.countFailure(start.plusSeconds(200))).isFalse();
        // 40초 간격이면 5분 안에 10번이 되지 않는다.
        for (int i = 0; i < 30; i++) {
            assertThat(handlers.countFailure(start.plusSeconds(1000 + 40 * i))).isFalse();
        }
    }

    @Test
    void operatorAccountsAreReadStrictly() {
        AdminAccounts admins = new AdminAccounts(" KAKAO:123 , GOOGLE:abc ,");

        assertThat(admins.contains("KAKAO", "123")).isTrue();
        assertThat(admins.contains("GOOGLE", "123")).isFalse();
        assertThat(new AdminAccounts("").contains("KAKAO", "")).isFalse();
        for (String wrong : new String[] {"123", "kakao:123", "NAVER:1", "KAKAO:", "KAKAO:1;GOOGLE:2 x"}) {
            assertThatThrownBy(() -> new AdminAccounts(wrong)).hasMessageContaining("LOGLINE_ADMIN_ACCOUNTS")
                    .message().doesNotContain(wrong + " ");
        }
    }
}
