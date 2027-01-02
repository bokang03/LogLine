package com.logline.domain.blog.service;

import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.blog.repository.BlogRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
class OwnedBlogs implements BlogOwners {

    private final BlogRepository blogs;

    OwnedBlogs(BlogRepository blogs) {
        this.blogs = blogs;
    }

    @Override
    public Optional<Long> idOfOwner(long memberId) {
        return blogs.idOfOwner(memberId);
    }
}
