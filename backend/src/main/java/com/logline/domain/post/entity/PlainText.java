package com.logline.domain.post.entity;

import java.text.Normalizer;

/** 제목과 태그의 글자를 DB에 넣을 수 있게 다듬는다. */
public final class PlainText {

    private PlainText() {
    }

    /** NFC로 바꾸고 제어 문자와 짝 없는 대리 문자를 지운 뒤 앞뒤 공백을 버린다. */
    static String clean(String value) {
        StringBuilder kept = new StringBuilder(value.length());
        value.codePoints()
                .filter(c -> !Character.isISOControl(c) && !isSurrogate(c))
                .forEach(kept::appendCodePoint);
        return Normalizer.normalize(kept, Normalizer.Form.NFC).strip();
    }

    /** NUL은 DB에 저장할 수 없고 짝 없는 대리 문자는 다른 글자로 바뀐다. 그것만 지운다. */
    public static String storable(String value) {
        if (value.codePoints().noneMatch(c -> c == 0 || isSurrogate(c))) {
            return value;
        }
        StringBuilder kept = new StringBuilder(value.length());
        value.codePoints().filter(c -> c != 0 && !isSurrogate(c)).forEach(kept::appendCodePoint);
        return kept.toString();
    }

    private static boolean isSurrogate(int c) {
        return c >= 0xD800 && c <= 0xDFFF;
    }

    static int length(String value) {
        return value.codePointCount(0, value.length());
    }
}
