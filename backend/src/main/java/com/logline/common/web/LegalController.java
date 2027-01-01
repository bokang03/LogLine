package com.logline.common.web;

import com.logline.common.legal.DocumentVersions;
import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.servlet.ModelAndView;

/** 약관과 개인정보처리방침. 누구나 읽는 문서라 블로그 주소에 둔다. */
@Controller
@OnSite(Site.BLOG)
class LegalController {

    private final String contact;

    LegalController(@Value("${logline.contact}") String contact) {
        this.contact = contact;
    }

    @GetMapping("/terms")
    ModelAndView terms() {
        return new ModelAndView("legal/terms").addObject("version", DocumentVersions.TERMS)
                .addObject("contact", contact);
    }

    @GetMapping("/privacy")
    ModelAndView privacy() {
        return new ModelAndView("legal/privacy").addObject("version", DocumentVersions.PRIVACY);
    }
}
