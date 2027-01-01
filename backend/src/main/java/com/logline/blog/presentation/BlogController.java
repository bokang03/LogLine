package com.logline.blog.presentation;

import com.logline.blog.application.ChangeBlogSettings;
import com.logline.blog.query.BlogQueries;
import com.logline.common.security.SessionUser;
import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import com.logline.common.site.SiteAddresses;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 설계 3.4. 권한은 붙이지 않았으므로 회원만 부를 수 있다. */
@RestController
@OnSite(Site.APP)
class BlogController {

    record Change(String name, String intro, String theme) {
    }

    record BlogView(String handle, String name, String intro, String theme, String url,
            BlogQueries.Suspension suspension) {
    }

    private final BlogQueries blogs;
    private final ChangeBlogSettings settings;
    private final SiteAddresses addresses;

    BlogController(BlogQueries blogs, ChangeBlogSettings settings, SiteAddresses addresses) {
        this.blogs = blogs;
        this.settings = settings;
        this.addresses = addresses;
    }

    @GetMapping("/api/blog")
    BlogView blog() {
        return view(SessionUser.current().memberId());
    }

    @PutMapping("/api/blog")
    BlogView change(@RequestBody Change change) {
        long memberId = SessionUser.current().memberId();
        if (!settings.change(memberId, change.name(), change.intro(), change.theme())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return view(memberId);
    }

    private BlogView view(long memberId) {
        BlogQueries.Settings blog = blogs.ofOwner(memberId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        return new BlogView(blog.handle(), blog.name(), blog.intro(), blog.theme(),
                addresses.blogOrigin() + "/@" + blog.handle(), blog.suspension());
    }
}
