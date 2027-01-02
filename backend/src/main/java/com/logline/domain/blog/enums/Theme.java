package com.logline.domain.blog.enums;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;

public enum Theme {
    BASIC, PAPER, NIGHT;

    public static Theme of(String value) {
        if (value == null) {
            throw RuleViolation.invalid("theme", Reason.REQUIRED);
        }
        for (Theme theme : values()) {
            if (theme.name().equals(value)) {
                return theme;
            }
        }
        throw RuleViolation.invalid("theme", Reason.FORMAT);
    }
}
