package com.logline.post;

import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** 글 목록은 개발 5번 작업에서 만든다. */
@Controller
@OnSite(Site.APP)
class PostsController {

    @GetMapping("/posts")
    String posts() {
        return "post/list";
    }
}
