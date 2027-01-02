package com.logline.post.application;

import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import com.logline.post.domain.BodySanitizer;
import com.logline.post.domain.SanitizedBody;
import com.logline.post.domain.StoredBody;
import java.util.Optional;
import org.springframework.stereotype.Service;

/**
 * 화면에 낼 본문을 주는 하나뿐인 길(설계 4.2). 비어 있으면 본문 대신 "이 글을 지금 표시할 수 없어요."를
 * 보인다. 저장한 HTML을 그대로 돌려주는 다른 길은 만들지 않는다.
 */
@Service
public class ShownBodies {

    private final BodySanitizer sanitizer;
    private final SanitizeFailures failures;

    ShownBodies(BodySanitizer sanitizer, SanitizeFailures failures) {
        this.sanitizer = sanitizer;
        this.failures = failures;
    }

    public Optional<SanitizedBody> of(StoredBody stored) {
        try {
            return Optional.of(sanitizer.restore(stored.html(), stored.version()));
        } catch (RuleViolation e) {
            // 차례가 없는 것은 글의 문제가 아니다.
            if (e.rule() != Rule.BUSY) {
                failures.add(stored.postId(), stored.html().length());
            }
            return Optional.empty();
        }
    }
}
