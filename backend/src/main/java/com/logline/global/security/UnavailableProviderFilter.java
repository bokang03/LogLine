package com.logline.global.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/** 다른 제공자는 404, 키를 넣지 않은 제공자(개발 PC)는 로그인 실패 화면으로 보낸다. */
class UnavailableProviderFilter extends OncePerRequestFilter {

    private static final Set<String> SUPPORTED = Set.of("kakao", "google");

    private final RequestMatcher start = PathPatternRequestMatcher.withDefaults()
            .matcher("/oauth2/authorization/{provider}");
    private final RequestMatcher callback = PathPatternRequestMatcher.withDefaults()
            .matcher("/login/oauth2/code/{provider}");
    private final Set<String> configured;

    UnavailableProviderFilter(Set<String> configured) {
        this.configured = configured;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        RequestMatcher.MatchResult match = start.matcher(request);
        if (!match.isMatch()) {
            match = callback.matcher(request);
        }
        if (match.isMatch()) {
            String provider = match.getVariables().get("provider");
            if (!SUPPORTED.contains(provider)) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            if (!configured.contains(provider)) {
                LoginRedirect.seeOther(response, "/login?error=LOGIN_FAILED");
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
