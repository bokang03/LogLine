package com.logline.global.security;

import com.logline.global.exception.SessionLimit;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 로그인 시작은 세션을 만드는 단순 GET이라, 만들기 전에 횟수를 센다.
 * 세션이 상한에 닿았으면 여기서 알아챈다. Spring Security의 필터 안에서 만들다 실패하면 500이 된다.
 */
class LoginStartFilter extends OncePerRequestFilter {

    /** 제공자로 보내는 필터와 같은 방식으로 주소를 맞춰야 인코딩으로 돌아가지 못한다. */
    private final RequestMatcher start = PathPatternRequestMatcher.withDefaults()
            .matcher("/oauth2/authorization/{provider}");
    private final RateLimiter limit;

    LoginStartFilter(RateLimiter limit) {
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (start.matches(request)) {
            // 프록시의 전달 헤더는 믿지 않는다. 연결한 주소로 센다.
            if (limit.tryAcquire(request.getRemoteAddr()) > 0) {
                LoginRedirect.seeOther(response, "/login?error=LOGIN_FAILED");
                return;
            }
            try {
                request.getSession(true);
            } catch (IllegalStateException e) {
                if (!SessionLimit.reached(e)) {
                    throw e;
                }
                SessionLimit.report();
                LoginRedirect.seeOther(response, "/login?error=LOGIN_FAILED");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
