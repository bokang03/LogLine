package com.logline.blog.domain;

import com.logline.common.rule.Texts;

public record BlogName(String value) {

    public BlogName {
        value = Texts.line("name", value, 1, 50);
    }
}
