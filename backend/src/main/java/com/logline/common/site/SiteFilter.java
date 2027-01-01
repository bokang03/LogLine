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

    SiteFilter(SiteAddresses addresses, SecurityHeaders headers) {
        this.addresses = addresses;
        this.headers = headers;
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
        request.setAttribute("reportTarget", original != null ? original : request.getRequestURI());
        headers.apply(site, response);

        HttpServletRequest visible = site == Site.APP ? request : new AnonymousRequest(request);
        if (request.getDispatcherType() != DispatcherType.ERROR) {
            if (known == null) {
                response.sendError(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            if (site == Site.BLOG && !"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod())) {
                response.setHeader("Allow", "GET, HEAD");
                response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
                return;
            }
        }
        chain.doFilter(visible, response);
    }

    /** 블로그 주소에서는 쿠키가 와도 없는 것으로 보고, 세션을 읽거나 만들 수 없다. */
    private static final class AnonymousRequest extends HttpServletRequestWrapper {

        AnonymousRequest(HttpServletRequest request) {
            super(request);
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
