package com.logline.common.security;

import com.logline.common.site.Site;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 회원에게 답하는 모든 /api/ 응답에 그 회원의 주소를 담는다(설계 4.6). 화면은 본문을 쓰기 전에 비교한다.
 * 주소는 바뀌지 않으므로 로그인할 때 세션에 담은 값을 쓴다(DB를 읽지 않는다).
 * 거절 응답에도 붙도록 Origin과 CSRF를 확인하기 전에 실행한다.
 */
class MemberHandle extends OncePerRequestFilter {

    static final String HEADER = "X-Member-Handle";

    static void write(HttpServletRequest request, HttpServletResponse response, SessionUser user) {
        if (user != null && user.isMember() && Site.isApi(request)) {
            response.setHeader(HEADER, user.handle());
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        write(request, response, SessionUser.current());
        chain.doFilter(request, response);
    }
}
