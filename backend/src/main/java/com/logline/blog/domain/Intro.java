package com.logline.blog.domain;

import com.logline.common.rule.Texts;

public record Intro(String value) {

    public Intro {
        value = Texts.lines("intro", value, 0, 300);
    }
}
