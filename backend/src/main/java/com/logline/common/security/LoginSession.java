package com.logline.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.List;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;

/** 로그인과 가입에 성공했을 때 세션 번호와 CSRF 토큰을 새로 만든다(설계 3.3). */
public class LoginSession {

    static final Duration MEMBER_TIMEOUT = Duration.ofHours(12);
    static final Duration OTHER_TIMEOUT = Duration.ofMinutes(30);

    private final SecurityContextRepository contexts;
    private final CsrfTokenRepository tokens;
    private final CsrfTokenRequestHandler tokenHandler;

    LoginSession(SecurityContextRepository contexts, CsrfTokenRepository tokens,
            CsrfTokenRequestHandler tokenHandler) {
        this.contexts = contexts;
        this.tokens = tokens;
        this.tokenHandler = tokenHandler;
    }

    public void signIn(HttpServletRequest request, HttpServletResponse response, SessionUser user) {
        request.getSession(true);
        request.changeSessionId();

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);

        tokens.saveToken(null, request, response);
        CsrfToken token = tokens.generateToken(request);
        tokens.saveToken(token, request, response);
        // 이 응답에서 읽는 토큰도 새 값이 되게 한다.
        tokenHandler.handle(request, response, () -> token);

        MemberHandle.write(request, response, user);

        Duration timeout = user.isMember() ? MEMBER_TIMEOUT : OTHER_TIMEOUT;
        request.getSession().setMaxInactiveInterval((int) timeout.toSeconds());
    }
}
