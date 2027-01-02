package com.logline.domain.blog.entity;

import com.logline.global.exception.rule.Texts;

public record BlogName(String value) {

    public BlogName {
        value = Texts.line("name", value, 1, 50);
    }
}
