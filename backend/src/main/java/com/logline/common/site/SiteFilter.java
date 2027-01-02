package com.logline.common.site;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.util.Collections;
import java.util.Enumeration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 설계 1.2의 규칙 2·3. 주소를 정하고 헤더를 붙인다. 추적 ID 필터 바로 다음에 실행한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class SiteFilter extends OncePerRequestFilter {

    private final SiteAddresses addresses;
    private final SecurityHeaders headers;

    private final AppScreen screen;

    SiteFilter(SiteAddresses addresses, SecurityHeaders headers, AppScreen screen) {
        this.addresses = addresses;
        this.headers = headers;
        this.screen = screen;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Site known = addresses.resolve(request.getHeader("Host")).orElse(null);
        // 모르는 Host에는 가장 엄격한 블로그 주소의 규칙을 쓴다.
        Site site = known == null ? Site.BLOG : known;
        request.setAttribute(Site.ATTRIBUTE, site);
        request.setAttribute("appUrl", addresses.appOrigin());
        Object original = request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI);
        String target = (original != null ? original : request.getRequestURI()).toString();
        // 미리보기 토큰은 다른 주소로 넘기지 않는다.
        request.setAttribute("reportTarget", target.startsWith("/preview/") ? "/" : target);
        headers.apply(site, response);
        screen.index().ifPresent(index -> response.setHeader(AppScreen.VERSION_HEADER, index.version()));

        HttpServletRequest visible = site == Site.APP ? request : new AnonymousRequest(request);
        if (request.getDispatcherType() != DispatcherType.ERROR) {
            boolean api = request.getRequestURI().startsWith("/api/") || request.getServletPath().startsWith("/api/");
            if (api) {
                request.setAttribute(Site.API_ATTRIBUTE, true);
            }
            if (known == null) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            if (site == Site.BLOG && !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod())) {
                response.setHeader("Allow", "GET, HEAD");
                response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                return;
            }
            // API는 작업 주소에만 있다. 메서드가 달라도 405로 존재를 알리지 않는다.
            if (site == Site.BLOG && api) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
        }
        chain.doFilter(visible, response);
    }

    /** 블로그 주소에서는 쿠키가 와도 없는 것으로 보고, 세션을 읽거나 만들 수 없다. */
    private static final class AnonymousRequest extends HttpServletRequestWrapper {

        private static final String COOKIE = "Cookie";

        AnonymousRequest(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getHeader(String name) {
            return COOKIE.equalsIgnoreCase(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return COOKIE.equalsIgnoreCase(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            return Collections.enumeration(Collections.list(super.getHeaderNames()).stream()
                    .filter(name -> !COOKIE.equalsIgnoreCase(name))
                    .toList());
        }

        @Override
        public Cookie[] getCookies() {
            return null;
        }

        @Override
        public String getRequestedSessionId() {
            return null;
        }

        @Override
        public HttpSession getSession(boolean create) {
            if (create) {
                throw new IllegalStateException("블로그 주소에서는 세션을 만들 수 없습니다.");
            }
            return null;
        }

        @Override
        public HttpSession getSession() {
            return getSession(true);
        }
    }
}
