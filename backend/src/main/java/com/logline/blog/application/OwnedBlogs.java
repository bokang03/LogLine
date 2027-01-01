package com.logline.blog.application;

import com.logline.blog.api.BlogOwners;
import com.logline.blog.domain.BlogRepository;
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
