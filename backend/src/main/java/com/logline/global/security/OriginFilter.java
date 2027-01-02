package com.logline.global.security;

import com.logline.global.site.SiteAddresses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/** 설계 1.2의 규칙 6. 변경 요청은 CSRF 토큰과 별개로 Origin이 작업 주소여야 한다. 없어도 거부한다. */
class OriginFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final SiteAddresses addresses;

    OriginFilter(SiteAddresses addresses) {
        this.addresses = addresses;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!SAFE.contains(request.getMethod()) && !addresses.isAppOrigin(request.getHeader("Origin"))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        // 토큰은 세션에 있으므로 세션 없는 변경 요청은 맞을 수 없다. CsrfFilter까지 보내면 거절하면서도
        // 새 토큰을 담을 세션을 만들어, 누구나 요청 수만큼 세션을 만들 수 있다.
        if (!SAFE.contains(request.getMethod()) && request.getSession(false) == null) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(request, response);
    }
}
