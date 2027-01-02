package com.logline.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.global.exception.rule.Rule;
import org.junit.jupiter.api.Test;

/** A3. 모든 Rule에 같은 이름의 오류 코드가 있다. */
class ErrorCodeTest {

    @Test
    void everyRuleHasAnErrorCode() {
        assertThat(Rule.values()).isNotEmpty().allSatisfy(
                rule -> assertThat(ErrorCode.of(rule).name()).isEqualTo(rule.name()));
    }
}
