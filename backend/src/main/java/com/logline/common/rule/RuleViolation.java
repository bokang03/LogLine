package com.logline.common.rule;

import java.util.Map;

/** 규칙 위반. HTTP를 모른다. details는 응답의 details에 그대로 담긴다(설계 3.1). */
public final class RuleViolation extends RuntimeException {

    private final Rule rule;
    private final transient Map<String, Object> details;

    public RuleViolation(Rule rule) {
        this(rule, Map.of());
    }

    public RuleViolation(Rule rule, Map<String, Object> details) {
        super(rule.name());
        this.rule = rule;
        this.details = details;
    }

    public Rule rule() {
        return rule;
    }

    public Map<String, Object> details() {
        return details;
    }
}
