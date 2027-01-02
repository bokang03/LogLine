package com.logline.domain.post.entity;

import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 정화한 본문(설계 1.7). 정화기만 만든다. 다른 곳에서 만들면 구조 검사(A1)가 실패한다.
 * 글에 넣거나 화면에 내는 본문은 이 타입만 받는다.
 */
public record SanitizedBody(String html, int version) {

    public static final int MAX_BYTES = 512_000;

    public SanitizedBody {
        Objects.requireNonNull(html);
        if (version < 1) {
            throw new RuleViolation(Rule.INVALID_INPUT);
        }
        if (html.length() > MAX_BYTES || html.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new RuleViolation(Rule.BODY_TOO_LONG);
        }
    }

    /** 본문은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "SanitizedBody[version=" + version + ", length=" + html.length() + "]";
    }
}
