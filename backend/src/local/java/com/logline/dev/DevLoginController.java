package com.logline.dev;

import com.logline.common.security.LoginSession;
import com.logline.common.security.MemberDirectory;
import com.logline.common.security.SessionUser;
import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

/** 개발 PC의 시험 로그인. 소셜 키 없이 가입부터 해 볼 수 있다. 배포 파일에는 이 코드가 없다. */
@Controller
@Profile("local")
@OnSite(Site.APP)
class DevLoginController {

    private static final Logger log = LoggerFactory.getLogger(DevLoginController.class);
    private static final List<String> USERS = List.of("1", "2", "3");

    private final MemberDirectory members;
    private final LoginSession session;
    private final String appUrl;

    DevLoginController(MemberDirectory members, LoginSession session,
            @Value("${logline.app-url}") String appUrl) {
        this.members = members;
        this.session = session;
        this.appUrl = appUrl;
    }

    @EventListener(ApplicationReadyEvent.class)
    void announce() {
        log.info("개발용 로그인: {}/dev/login", appUrl);
    }

    @ResponseBody
    @GetMapping("/dev/login")
    ResponseEntity<String> form(HttpServletRequest request) {
        String token = ((CsrfToken) request.getAttribute(CsrfToken.class.getName())).getToken();
        String buttons = USERS.stream()
                .map(user -> "<p><button name=\"user\" value=\"" + user + "\">시험 사용자 " + user + "</button></p>")
                .collect(Collectors.joining());
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .body("<!DOCTYPE html><html lang=\"ko\"><meta charset=\"utf-8\"><title>개발용 로그인</title>"
                        + "<h1>개발용 로그인</h1><form method=\"post\" action=\"/dev/login\">"
                        + "<input type=\"hidden\" name=\"_csrf\" value=\"" + token + "\">" + buttons + "</form></html>");
    }

    @PostMapping("/dev/login")
    void login(@RequestParam("user") String user, HttpServletRequest request, HttpServletResponse response) {
        if (!USERS.contains(user)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String subject = "dev-user-" + user;
        SessionUser signedIn = members.findMemberId("LOCAL", subject)
                .map(SessionUser::member)
                .orElseGet(() -> SessionUser.signingUp("LOCAL", subject));
        session.signIn(request, response, signedIn);
        response.setStatus(HttpServletResponse.SC_SEE_OTHER);
        response.setHeader("Location", signedIn.isMember() ? "/posts" : "/signup");
    }
}
