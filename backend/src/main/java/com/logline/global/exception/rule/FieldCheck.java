package com.logline.global.exception.rule;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 틀린 칸을 첫 칸에서 멈추지 않고 모두 모은다. */
public final class FieldCheck {

    private final List<InvalidField> fields = new ArrayList<>();

    /** 값 객체를 만든다. 형식이 틀리면 칸을 적어 두고 null을 돌려준다. */
    public <T> T check(Supplier<T> value) {
        try {
            return value.get();
        } catch (RuleViolation violation) {
            if (violation.rule() != Rule.INVALID_INPUT) {
                throw violation;
            }
            fields.addAll(violation.fields());
            return null;
        }
    }

    public void throwIfInvalid() {
        if (!fields.isEmpty()) {
            throw RuleViolation.invalid(fields);
        }
    }
}
