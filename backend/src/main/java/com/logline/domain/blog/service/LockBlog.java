package com.logline.domain.blog.service;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.blog.repository.BlogRepository;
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
