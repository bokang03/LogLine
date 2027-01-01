package com.logline.account.domain;

import com.logline.common.rule.Texts;

public record Nickname(String value) {

    public Nickname {
        value = Texts.line("nickname", value, 1, 20);
    }

    @Override
    public String toString() {
        return "Nickname";
    }
}
