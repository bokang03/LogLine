package com.logline.common.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

/** 소셜 로그인의 성공과 실패(설계 3.3, 6.5). 제공자가 보낸 글과 식별자는 로그에 남기지 않는다. */
class SocialLoginHandlers {

    private static final Logger log = LoggerFactory.getLogger(SocialLoginHandlers.class);
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final int ALERT_AT = 10;

    /**
     * 운영자 알림에 세는 실패: 연결 실패·시간 초과, 5xx, 클라이언트 인증 오류, 서명 키와 ID 토큰 오류.
     * 시작 기록이 없거나 state·인가 코드가 틀린 콜백은 누구나 만들 수 있어 세지 않는다.
     */
    private static final Set<String> PROVIDER_FAILURES = Set.of("invalid_token_response", "invalid_client",
            "unauthorized_client", "server_error", "temporarily_unavailable", "invalid_id_token", "invalid_nonce");

    private final MemberDirectory members;
    private final LoginSession session;
    private final Deque<Instant> failures = new ArrayDeque<>();
    private Instant alerted;

    SocialLoginHandlers(MemberDirectory members, LoginSession session) {
        this.members = members;
        this.session = session;
    }

    void success(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        OAuth2AuthenticationToken token = (OAuth2AuthenticationToken) authentication;
        String provider = token.getAuthorizedClientRegistrationId().toUpperCase(Locale.ROOT);
        String subject = token.getPrincipal().getName();
        // users.social_id는 255자까지다. 넘으면 가입할 수 없으므로 로그인시키지 않는다.
        if (subject.length() > 255) {
            discard(request);
            fail(response, "subject_too_long", true);
            return;
        }
        SessionUser user;
        try {
            user = members.findMemberId(provider, subject)
                    .map(SessionUser::member)
                    .orElseGet(() -> SessionUser.signingUp(provider, subject));
        } catch (RuntimeException e) {
            // 제공자의 ID 토큰이 든 로그인 상태를 남기지 않는다.
            discard(request);
            throw e;
        }
        session.signIn(request, response, user);
        LoginRedirect.seeOther(response, user.isMember() ? "/posts" : "/signup");
    }

    void failure(HttpServletRequest request, HttpServletResponse response, AuthenticationException error) {
        String code = error instanceof OAuth2AuthenticationException oauth ? oauth.getError().getErrorCode() : "";
        if ("access_denied".equals(code)) {
            log.atInfo().addKeyValue("event", "login_cancelled").log("login cancelled");
            LoginRedirect.seeOther(response, "/login?error=CANCELLED");
            return;
        }
        // 콜백 주소의 error 값은 브라우저로 누구나 적을 수 있다. 세지 않는다.
        boolean fromProvider = request.getParameter("error") == null && PROVIDER_FAILURES.contains(code);
        // 코드는 제공자가 보낼 수도 있는 글이므로 아는 값만 남긴다.
        boolean known = PROVIDER_FAILURES.contains(code) || "authorization_request_not_found".equals(code)
                || "invalid_state_parameter".equals(code) || "invalid_grant".equals(code);
        fail(response, known ? code : "provider_error", fromProvider);
    }

    private void discard(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        if (request.getSession(false) != null) {
            request.getSession(false).invalidate();
        }
    }

    private void fail(HttpServletResponse response, String reason, boolean count) {
        log.atInfo().addKeyValue("event", "login_failed").addKeyValue("reason", reason).log("login failed");
        if (count && countFailure(Instant.now())) {
            log.atError().addKeyValue("event", "login_failures_repeated").addKeyValue("alert", true)
                    .log("social login is failing repeatedly");
        }
        LoginRedirect.seeOther(response, "/login?error=LOGIN_FAILED");
    }

    /** 5분 안에 10번 실패하면 알린다. 알림은 5분에 한 번까지다. */
    synchronized boolean countFailure(Instant now) {
        failures.addLast(now);
        if (failures.size() > ALERT_AT) {
            failures.removeFirst();
        }
        if (failures.size() < ALERT_AT || failures.getFirst().isBefore(now.minus(WINDOW))
                || (alerted != null && now.isBefore(alerted.plus(WINDOW)))) {
            return false;
        }
        alerted = now;
        return true;
    }
}
