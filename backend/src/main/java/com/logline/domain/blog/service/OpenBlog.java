package com.logline.domain.blog.service;

import com.logline.domain.blog.api.BlogOpening;
import com.logline.domain.blog.entity.BlogName;
import com.logline.domain.blog.entity.Handle;
import com.logline.domain.blog.repository.BlogRepository;
import com.logline.global.exception.rule.FieldCheck;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import org.springframework.stereotype.Service;

@Service
class OpenBlog implements BlogOpening {

    private final BlogRepository blogs;

    OpenBlog(BlogRepository blogs) {
        this.blogs = blogs;
    }

    @Override
    public void check(FieldCheck fields, String handle, String blogName) {
        fields.check(() -> new Handle(handle));
        if (!isBlank(blogName)) {
            // 가입 화면의 칸 이름은 blogName이다.
            fields.check(() -> {
                try {
                    return new BlogName(blogName);
                } catch (RuleViolation violation) {
                    throw RuleViolation.invalid("blogName", violation.fields().getFirst().reason());
                }
            });
        }
    }

    @Override
    public void checkAllowed(String handle) {
        if (new Handle(handle).reserved()) {
            throw new RuleViolation(Rule.HANDLE_RESERVED);
        }
    }

    @Override
    public void open(long ownerId, String handle, String blogName, String ownerNickname) {
        Handle address = new Handle(handle);
        blogs.insert(ownerId, address, new BlogName(isBlank(blogName) ? ownerNickname + "의 블로그" : blogName));
        // 넣은 뒤에 확인한다. 먼저 확인하면 커밋 전인 탈퇴를 못 보고, 넣기는 탈퇴가 끝난 뒤에 성공한다.
        if (blogs.retired(address)) {
            throw new RuleViolation(Rule.HANDLE_TAKEN);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
