package com.logline.domain.account.controller;

import com.logline.domain.account.dto.response.SessionView;
import com.logline.domain.account.dto.request.SignupRequest;
import com.logline.domain.account.dto.response.AccountView;
import com.logline.domain.account.repository.AccountQueries;
import com.logline.domain.account.service.SignUp;
import com.logline.global.exception.rule.Quota;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.security.Access;
import com.logline.global.security.LoginSession;
import com.logline.global.security.RateLimiter;
import com.logline.global.security.SessionUser;
import com.logline.global.site.OnSite;
import com.logline.global.site.Site;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 설계 3.3. */
@RestController
@OnSite(Site.APP)
class AccountController {

    private final SessionViews sessions;
    private final AccountQueries accounts;
    private final SignUp signUp;
    private final LoginSession login;
    private final RateLimiter sessionLimit;

    AccountController(SessionViews sessions, AccountQueries accounts, SignUp signUp, LoginSession login,
            RateLimiter sessionRateLimiter) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.signUp = signUp;
        this.login = login;
        this.sessionLimit = sessionRateLimiter;
    }

    @Access(Access.Level.PUBLIC)
    @GetMapping("/api/session")
    SessionView session(HttpServletRequest request, HttpServletResponse response) {
        // 프록시의 전달 헤더는 믿지 않는다. 연결한 주소로 센다.
        long retryAfter = sessionLimit.tryAcquire(request.getRemoteAddr());
        if (retryAfter > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        return sessions.of(request, SessionUser.current());
    }

    @Access(Access.Level.PUBLIC)
    @DeleteMapping("/api/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    @Access(Access.Level.SIGNED_IN)
    @PostMapping("/api/signup")
    @ResponseStatus(HttpStatus.CREATED)
    SessionView signup(@RequestBody SignupRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        SessionUser user = SessionUser.current();
        if (user.isMember()) {
            throw new RuleViolation(Rule.ALREADY_MEMBER);
        }
        long memberId = signUp.signUp(user.provider(), user.subject(), new SignUp.Command(body.nickname(),
                body.handle(), body.blogName(), Boolean.TRUE.equals(body.terms()),
                Boolean.TRUE.equals(body.privacy()), Boolean.TRUE.equals(body.age14())));
        SessionUser member = SessionUser.member(memberId, body.handle());
        login.signIn(request, response, member);
        return sessions.of(request, member);
    }

    @GetMapping("/api/account")
    AccountView account() {
        long memberId = SessionUser.current().memberId();
        AccountQueries.Profile profile = accounts.profile(memberId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        return new AccountView(profile.provider(), profile.nickname(), profile.handle(), profile.joinedAt(),
                accounts.consents(memberId), profile.usedBytes(), Quota.IMAGE_BYTES);
    }
}
