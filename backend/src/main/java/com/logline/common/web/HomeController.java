package com.logline.common.web;

import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

@Controller
@OnSite({Site.BLOG, Site.APP})
class HomeController {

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
}
