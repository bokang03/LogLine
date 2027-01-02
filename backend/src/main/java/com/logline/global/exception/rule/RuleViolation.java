package com.logline.global.exception.rule;

import java.util.List;
import java.util.Map;

/** 규칙 위반. HTTP를 모른다. details와 fields는 응답에 그대로 담긴다(설계 3.1). */
public final class RuleViolation extends RuntimeException {

    private final Rule rule;
    private final transient Map<String, Object> details;
    private final transient List<InvalidField> fields;
    private boolean limit;

    public RuleViolation(Rule rule) {
        this(rule, Map.of());
    }

    public RuleViolation(Rule rule, Map<String, Object> details) {
        this(rule, details, List.of());
    }

    private RuleViolation(Rule rule, Map<String, Object> details, List<InvalidField> fields) {
        super(rule.name());
        this.rule = rule;
        this.details = details;
        this.fields = fields;
    }

    public static RuleViolation invalid(String name, InvalidField.Reason reason) {
        return invalid(List.of(new InvalidField(name, reason)));
    }

    public static RuleViolation invalid(List<InvalidField> fields) {
        return new RuleViolation(Rule.INVALID_INPUT, Map.of(), List.copyOf(fields));
    }

    /** 크기나 태그 수 한도에 걸린 거부. 응답은 같고 운영자에게 알리지 않는다(설계 6.2). */
    public static RuleViolation atLimit(Rule rule) {
        RuleViolation violation = new RuleViolation(rule);
        violation.limit = true;
        return violation;
    }

    public boolean limit() {
        return limit;
    }

    public Rule rule() {
        return rule;
    }

    public Map<String, Object> details() {
        return details;
    }

    public List<InvalidField> fields() {
        return fields;
    }
}
