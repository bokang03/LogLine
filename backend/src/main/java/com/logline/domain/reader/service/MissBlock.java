package com.logline.domain.reader.service;

import com.logline.global.security.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 토큰과 번호의 대량 시도 차단(설계 6.3). 같은 IP에서 1분에 404가 60회를 넘으면 10분 동안 아래 주소를
 * 읽지 않고 평소와 같은 404로 답한다. 다른 사이트가 보낸 요청의 404는 세지 않는다. 남의 사이트가 없는 주소를 잔뜩
 * 넣어 방문자를 막히게 할 수 없다. 공개 이미지가 있는 /i/에는 쓰지 않는다.
 */
@Configuration(proxyBeanMethods = false)
class MissBlock implements HandlerInterceptor, WebMvcConfigurer {

    private static final Logger log = LoggerFactory.getLogger("com.logline.domain.reader");
    private static final Duration BLOCKED_FOR = Duration.ofMinutes(10);
    private static final int REMEMBERED = 10_000;

    private final RateLimiter misses;
    private final Clock clock;
    private final Map<String, Instant> blocked = new LinkedHashMap<>();

    MissBlock(@Value("${logline.reader.miss-limit:60}") int limit, Clock clock) {
        this.misses = new RateLimiter(limit, REMEMBERED, clock);
        this.clock = clock;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // /t/**는 아직 없다. 9번 작업의 타임라인 공유 주소에서 쓴다.
        registry.addInterceptor(this).addPathPatterns("/p/**", "/t/**", "/preview/**").order(5);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 막힌 동안의 404도 평소와 같은 헤더여야 해서, 확인하기 전에 붙인다.
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.startsWith("/p/") || path.startsWith("/preview/")) {
            response.setHeader("X-Robots-Tag", "noindex, nofollow");
        }
        if (isBlocked(RateLimiter.key(request.getRemoteAddr()))) {
            throw Addresses.notFound();
        }
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
            Exception error) {
        String address = RateLimiter.key(request.getRemoteAddr());
        // 막힌 동안의 404는 다시 세지 않는다. 풀리는 때가 밀리지 않는다.
        if (response.getStatus() == HttpServletResponse.SC_NOT_FOUND
                && !"cross-site".equals(request.getHeader("Sec-Fetch-Site")) && !isBlocked(address)
                && misses.tryAcquire(address) > 0) {
            block(address);
        }
    }

    private synchronized boolean isBlocked(String address) {
        Instant until = blocked.get(address);
        if (until == null) {
            return false;
        }
        if (clock.instant().isBefore(until)) {
            return true;
        }
        blocked.remove(address);
        return false;
    }

    private synchronized void block(String address) {
        blocked.put(address, clock.instant().plus(BLOCKED_FOR));
        if (blocked.size() > REMEMBERED) {
            blocked.remove(blocked.keySet().iterator().next());
        }
        // 주소는 남기지 않는다.
        log.atWarn().addKeyValue("event", "address_blocked_for_misses").addKeyValue("blocked", blocked.size())
                .log("too many missing addresses from one address");
    }
}
