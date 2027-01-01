package com.logline.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** 매 요청마다 세션의 회원이 DB에 있는지 본다. 탈퇴하면 다른 기기의 세션도 다음 요청에서 끝난다. */
class MemberExistsFilter extends OncePerRequestFilter {

    private final MemberDirectory members;

    MemberExistsFilter(MemberDirectory members) {
        this.members = members;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 화면 파일에는 사용자 정보가 없다.
        if (!request.getServletPath().startsWith("/assets/")) {
            SessionUser user = SessionUser.current();
            if (user != null && user.isMember() && !members.exists(user.memberId())) {
                HttpSession session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
            }
        }
        chain.doFilter(request, response);
    }
}
