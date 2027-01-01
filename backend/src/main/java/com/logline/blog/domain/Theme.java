package com.logline.blog.domain;

import com.logline.common.rule.InvalidField.Reason;
import com.logline.common.rule.RuleViolation;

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
