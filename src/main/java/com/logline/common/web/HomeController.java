package com.logline.common.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class HomeController {

    /** 로그인 기능이 아직 없어 비회원 화면만 있다. */
    @GetMapping("/")
    String home() {
        return "home";
    }
}
