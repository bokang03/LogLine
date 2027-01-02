package com.logline.global.exception.rule;

import com.logline.global.exception.rule.InvalidField.Reason;

/** 글자 값의 공통 검사. 길이는 DB의 char_length처럼 코드 포인트로 센다. */
public final class Texts {

    private Texts() {
    }

    /** 한 줄 값. 앞뒤 공백은 버린다. */
    public static String line(String field, String value, int min, int max) {
        return check(field, value == null ? null : value.strip(), min, max, false);
    }

    /** 여러 줄 값. 적은 그대로 둔다. */
    public static String lines(String field, String value, int min, int max) {
        return check(field, value, min, max, true);
    }

    private static String check(String field, String value, int min, int max, boolean multiline) {
        if (value == null || (min > 0 && value.isEmpty())) {
            throw RuleViolation.invalid(field, Reason.REQUIRED);
        }
        // NUL은 DB에 저장할 수 없고, 짝 없는 대리 문자는 다른 글자로 바뀐다.
        boolean unreadable = value.codePoints().anyMatch(c -> (c >= 0xD800 && c <= 0xDFFF)
                || (Character.isISOControl(c) && !(multiline && (c == '\n' || c == '\r' || c == '\t'))));
        if (unreadable) {
            throw RuleViolation.invalid(field, Reason.FORMAT);
        }
        int length = value.codePointCount(0, value.length());
        if (length < min) {
            throw RuleViolation.invalid(field, Reason.TOO_SHORT);
        }
        if (length > max) {
            throw RuleViolation.invalid(field, Reason.TOO_LONG);
        }
        return value;
    }
}
