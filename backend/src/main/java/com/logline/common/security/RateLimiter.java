package com.logline.common.security;

import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 1분 단위의 횟수 제한. 메모리에 두며 저장하는 키 수에 상한이 있다.
 * 상한을 넘으면 가장 오래 쓰지 않은 키를 지우므로 그 키의 횟수는 다시 0부터다.
 */
public final class RateLimiter {

    private static final long WINDOW_MILLIS = Duration.ofMinutes(1).toMillis();

    private record Window(long start, int count) {
    }

    private final int limit;
    private final Clock clock;
    private final Map<String, Window> windows;

    public RateLimiter(int limit, int maxKeys, Clock clock) {
        this.limit = limit;
        this.clock = clock;
        this.windows = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Window> eldest) {
                return size() > maxKeys;
            }
        };
    }

    /** 허용하면 0, 넘었으면 다시 시도할 수 있을 때까지의 초. */
    public synchronized long tryAcquire(String key) {
        long now = clock.millis();
        Window window = windows.get(key);
        if (window == null || now - window.start() >= WINDOW_MILLIS) {
            windows.put(key, new Window(now, 1));
            return 0;
        }
        if (window.count() >= limit) {
            return Math.max(1, (window.start() + WINDOW_MILLIS - now + 999) / 1000);
        }
        windows.put(key, new Window(window.start(), window.count() + 1));
        return 0;
    }

    synchronized int size() {
        return windows.size();
    }
}
