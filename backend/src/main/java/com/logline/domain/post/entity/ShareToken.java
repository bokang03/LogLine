package com.logline.domain.post.entity;

import java.util.regex.Pattern;

/** 링크 공유 주소의 22자 난수. */
public record ShareToken(String value) {

    private static final Pattern FORM = Pattern.compile("[A-Za-z0-9_-]{22}");

    public ShareToken {
        if (!FORM.matcher(value).matches()) {
            throw new IllegalArgumentException("not a share token");
        }
    }

    /** 주소를 아는 사람은 누구나 볼 수 있으므로 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ShareToken";
    }
}
