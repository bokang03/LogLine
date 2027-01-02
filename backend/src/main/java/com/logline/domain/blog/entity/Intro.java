package com.logline.domain.blog.entity;

import com.logline.global.exception.rule.Texts;

public record Intro(String value) {

    public Intro {
        value = Texts.lines("intro", value, 0, 300);
    }
}
