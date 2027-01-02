package com.logline.domain.blog.service;

import com.logline.domain.blog.entity.Blog;
import com.logline.domain.blog.entity.BlogName;
import com.logline.domain.blog.entity.Intro;
import com.logline.domain.blog.enums.Theme;
import com.logline.domain.blog.repository.BlogRepository;
import com.logline.global.exception.rule.FieldCheck;
import com.logline.global.util.LockRetry;
import org.springframework.stereotype.Service;

@Service
public class ChangeBlogSettings {

    private final BlogRepository blogs;
    private final LockRetry retry;

    ChangeBlogSettings(BlogRepository blogs, LockRetry retry) {
        this.blogs = blogs;
        this.retry = retry;
    }

    /** 회원의 블로그를 바꾼다. 블로그가 없으면(방금 탈퇴) false. */
    public boolean change(long ownerId, String name, String intro, String theme) {
        FieldCheck fields = new FieldCheck();
        BlogName newName = fields.check(() -> new BlogName(name));
        Intro newIntro = fields.check(() -> new Intro(intro));
        Theme newTheme = fields.check(() -> Theme.of(theme));
        fields.throwIfInvalid();

        return retry.inTransaction(() -> blogs.idOfOwner(ownerId)
                .flatMap(id -> {
                    blogs.lock(id);
                    return blogs.find(id);
                })
                .map(blog -> save(blog, newName, newIntro, newTheme))
                .orElse(false));
    }

    private boolean save(Blog blog, BlogName name, Intro intro, Theme theme) {
        blog.change(name, intro, theme);
        blogs.save(blog);
        return true;
    }
}
