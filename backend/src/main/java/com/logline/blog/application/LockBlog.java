package com.logline.blog.application;

import com.logline.blog.api.BlogLocks;
import com.logline.blog.domain.BlogRepository;
import org.springframework.stereotype.Service;

@Service
class LockBlog implements BlogLocks {

    private final BlogRepository blogs;

    LockBlog(BlogRepository blogs) {
        this.blogs = blogs;
    }

    @Override
    public void lock(long blogId) {
        blogs.lock(blogId);
    }
}
