package com.logline.domain.post.entity;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import java.util.Locale;

/** 제목. 0~100자이며 비어 있으면 발행할 수 없다. */
public record Title(String value) {

    private static final int MAX = 100;

    public Title {
        if (PlainText.length(value) > MAX) {
            throw RuleViolation.invalid("title", Reason.TOO_LONG);
        }
    }

    public static Title of(String raw) {
        return new Title(raw == null ? "" : PlainText.clean(raw));
    }

    public boolean isEmpty() {
        return value.isEmpty();
    }

    /** 검색용(NFC와 소문자) */
    public String searchText() {
        return value.toLowerCase(Locale.ROOT);
    }

    @Override
    public String toString() {
        return "Title[length=" + value.length() + "]";
    }
}
