package com.logline.common.security;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 정한 시간 단위(기본 1분)의 횟수 제한(설계 6장). 키는 IP 주소이거나 주소가 아닌 문자열(회원)이다. 메모리에 두며 저장하는 키 수에 상한이 있다.
 * IPv6는 앞 64비트를 한 키로 묶는다. 자리가 없으면 창이 끝난 키만 지우고, 그래도 없으면 새 키들을
 * 공용 키 하나(제한값의 10배)로 함께 센다. 살아 있는 키를 버리면 제한이 풀리기 때문이다.
 */
public final class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);
    private static final int SHARED_FACTOR = 10;

    private record Window(long start, int count) {
    }

    private final long windowMillis;
    private final int limit;
    private final int maxKeys;
    private final Clock clock;
    /** 창을 시작한 차례로 둔다. 창의 길이가 같으므로 끝난 키는 앞에 모여 있어 전체를 훑지 않는다. */
    private final LinkedHashMap<String, Window> windows = new LinkedHashMap<>();
    private Window shared;
    private long fullReported = Long.MIN_VALUE / 2;

    public RateLimiter(int limit, int maxKeys, Clock clock) {
        this(limit, Duration.ofMinutes(1), maxKeys, clock);
    }

    public RateLimiter(int limit, Duration window, int maxKeys, Clock clock) {
        this.windowMillis = window.toMillis();
        this.limit = limit;
        this.maxKeys = maxKeys;
        this.clock = clock;
    }

    /** 허용하면 0, 넘었으면 다시 시도할 수 있을 때까지의 초. */
    public synchronized long tryAcquire(String address) {
        String key = key(address);
        long now = clock.millis();
        Window window = windows.get(key);
        if (window != null && !ended(window, now)) {
            if (window.count() >= limit) {
                return wait(window, now);
            }
            windows.put(key, new Window(window.start(), window.count() + 1));
            return 0;
        }
        // 창이 끝난 키는 지웠다가 다시 넣어야 차례가 맨 뒤가 된다.
        windows.remove(key);
        if (windows.size() >= maxKeys) {
            removeEnded(now);
        }
        if (windows.size() < maxKeys) {
            windows.put(key, new Window(now, 1));
            return 0;
        }
        // 운영자 알림은 아니다. 새 키가 공용 키로 세어지는 상태를 알 수 있게 한다(리뷰 5).
        if (now - fullReported >= Duration.ofMinutes(1).toMillis()) {
            fullReported = now;
            log.atWarn().addKeyValue("event", "rate_limit_table_full").addKeyValue("limit", limit)
                    .log("new keys are counted together");
        }
        if (shared == null || ended(shared, now)) {
            shared = new Window(now, 1);
            return 0;
        }
        if (shared.count() >= (long) limit * SHARED_FACTOR) {
            return wait(shared, now);
        }
        shared = new Window(shared.start(), shared.count() + 1);
        return 0;
    }

    private void removeEnded(long now) {
        Iterator<Window> oldest = windows.values().iterator();
        while (oldest.hasNext() && ended(oldest.next(), now)) {
            oldest.remove();
        }
    }

    private boolean ended(Window window, long now) {
        return now - window.start() >= windowMillis;
    }

    private long wait(Window window, long now) {
        return Math.max(1, (window.start() + windowMillis - now + 999) / 1000);
    }

    /** IPv4가 IPv6 표기(::ffff:)로 와도 IPv4가 된다. 주소를 찾아보지(DNS) 않는다. */
    private static String key(String address) {
        int zone = address.indexOf('%');
        try {
            InetAddress parsed = InetAddress.ofLiteral(zone < 0 ? address : address.substring(0, zone));
            return parsed instanceof Inet6Address
                    ? HexFormat.of().formatHex(parsed.getAddress(), 0, 8) + "/64"
                    : parsed.getHostAddress();
        } catch (IllegalArgumentException notAnAddress) {
            return address;
        }
    }

    synchronized int size() {
        return windows.size();
    }
}
