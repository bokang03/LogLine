package com.logline.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LimitsTest {

    @Test
    void rateLimiterKeepsABoundedNumberOfAddresses() {
        RateLimiter limiter = new RateLimiter(2, 3, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < 100; i++) {
            limiter.tryAcquire("address-" + i);
        }
        assertThat(limiter.size()).isEqualTo(3);
    }

    @Test
    void aBlockedAddressStaysBlockedAfterManyOtherAddresses() {
        RateLimiter limiter = new RateLimiter(120, 10_000, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        for (int i = 0; i < 120; i++) {
            limiter.tryAcquire("198.51.100.1");
        }
        assertThat(limiter.tryAcquire("198.51.100.1")).isEqualTo(60);
        for (int i = 0; i < 10_001; i++) {
            limiter.tryAcquire("other-" + i);
        }
        assertThat(limiter.tryAcquire("198.51.100.1")).isEqualTo(60);
    }

    @Test
    void addressesOfOneIpv6NetworkShareACountAndMappedIpv4IsIpv4() {
        RateLimiter limiter = new RateLimiter(2, 100, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        assertThat(limiter.tryAcquire("2001:db8:1:2::1")).isZero();
        assertThat(limiter.tryAcquire("2001:db8:1:2:ffff:ffff:ffff:ffff")).isZero();
        assertThat(limiter.tryAcquire("2001:0db8:0001:0002:0:0:0:9")).isEqualTo(60);
        assertThat(limiter.tryAcquire("2001:db8:1:3::1")).isZero();

        assertThat(limiter.tryAcquire("192.0.2.7")).isZero();
        assertThat(limiter.tryAcquire("::ffff:192.0.2.7")).isZero();
        assertThat(limiter.tryAcquire("0:0:0:0:0:ffff:c000:207")).isEqualTo(60);
        assertThat(limiter.tryAcquire("::ffff:192.0.2.8")).isZero();
    }

    /** 자리가 없으면 살아 있는 키는 두고, 새 키들을 공용 키 하나(제한값의 10배)로 센다. */
    @Test
    void newAddressesShareOneCountWhenFullAndEndedWindowsGiveUpTheirPlace() {
        AtomicLong now = new AtomicLong();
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
        RateLimiter limiter = new RateLimiter(2, 2, clock);
        limiter.tryAcquire("a");
        now.set(30_000);
        limiter.tryAcquire("b");
        for (int i = 0; i < 20; i++) {
            assertThat(limiter.tryAcquire("new-" + i)).as("공용 " + i).isZero();
        }
        assertThat(limiter.tryAcquire("new-20")).isEqualTo(60);
        // 살아 있는 키는 자기 횟수를 그대로 쓴다.
        assertThat(limiter.tryAcquire("b")).isZero();
        assertThat(limiter.tryAcquire("b")).isPositive();

        // a의 창만 끝났다. 새 키 하나가 그 자리를 받고, 그다음 새 키는 다시 공용이다.
        now.set(61_000);
        assertThat(limiter.tryAcquire("c")).isZero();
        assertThat(limiter.tryAcquire("c")).isZero();
        assertThat(limiter.tryAcquire("c")).isEqualTo(60);
        assertThat(limiter.size()).isEqualTo(2);
        assertThat(limiter.tryAcquire("d")).isEqualTo(29);
    }

    @Test
    void anAlertIsNotRepeatedWithinFiveMinutes() {
        SocialLoginHandlers handlers = new SocialLoginHandlers(null, null);
        Instant start = Instant.parse("2027-01-01T00:00:00Z");
        int alerts = 0;
        for (int i = 0; i < 100; i++) {
            alerts += handlers.countFailure(start.plusSeconds(i)) ? 1 : 0;
        }
        assertThat(alerts).isEqualTo(1);
        // 첫 알림(9초)에서 5분이 지난 뒤에도 실패가 이어지면 다시 한 번 알린다.
        for (int i = 300; i < 320; i++) {
            alerts += handlers.countFailure(start.plusSeconds(i)) ? 1 : 0;
        }
        assertThat(alerts).isEqualTo(2);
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
