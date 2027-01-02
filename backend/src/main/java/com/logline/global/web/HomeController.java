package com.logline.global.web;

import com.logline.global.site.AppScreen;
import com.logline.global.site.OnSite;
import com.logline.global.site.Site;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@OnSite({Site.BLOG, Site.APP})
class HomeController {

    private static final MediaType HTML = new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8);

    private final AppScreen screen;

    HomeController(AppScreen screen) {
        this.screen = screen;
    }

    /** 블로그 주소는 서비스 소개, 작업 주소는 내 글로 보낸다(설계 3.2). */
    @GetMapping("/")
    ModelAndView home(HttpServletRequest request) {
        if (Site.of(request) == Site.BLOG) {
            return new ModelAndView("home");
        }
        RedirectView posts = new RedirectView("/posts", true);
        posts.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(posts);
    }

    /** 설계 3.10의 화면 경로. 모두 같은 index.html이고 화면은 React가 고른다. */
    @OnSite(Site.APP)
    @ResponseBody
    @GetMapping({"/login", "/signup", "/posts", "/posts/**", "/timelines", "/timelines/**", "/blog/settings",
        "/account", "/reports/new", "/admin/reports", "/admin/reports/**"})
    ResponseEntity<String> screen() {
        return screen.index()
                .map(index -> ResponseEntity.ok().contentType(HTML).body(index.html()))
                // 개발 중에 화면을 아직 묶지 못한 짧은 순간. 운영은 파일이 없으면 시작하지 않는다.
                .orElseGet(() -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                        .contentType(HTML)
                        .header(HttpHeaders.RETRY_AFTER, "2")
                        .body("<!DOCTYPE html><html lang=\"ko\"><meta charset=\"utf-8\"><title>LogLine</title>"
                                + "<p>화면을 만드는 중이에요. 잠시 뒤 새로고침해 주세요.</p></html>"));
    }
}
