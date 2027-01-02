package com.logline.domain.post.sanitizer;

import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.SanitizedPost;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * 본문 정화(설계 4.1, 4.2). DB를 부르지 않는다. 계산이 길어 트랜잭션 안에서 부르면 예외다.
 * 처리할 수 없으면 RuleViolation(SANITIZE_FAILED, BODY_TOO_LONG), 차례가 없으면 BUSY다.
 */
public interface BodySanitizer {

    /** 지금의 규칙 버전 */
    int version();

    /** 본문이 가리키는 이미지 키. 호출자가 짧은 트랜잭션에서 쓸 수 있는지 확인해 sanitize에 넘긴다. */
    List<String> imageKeys(String html);

    /** 회원의 저장. 한 회원은 계산의 한 자리만 쓴다. */
    List<String> imageKeys(long memberId, String html);

    /** 사용자가 보낸 본문. usableImages에 없는 이미지는 지운다. */
    SanitizedPost sanitize(String html, Set<String> usableImages);

    /** 회원의 저장. 한 회원은 계산의 한 자리만 쓴다. */
    SanitizedPost sanitize(long memberId, String html, Set<String> usableImages);

    /**
     * 저장해 둔 본문을 지금 규칙으로 다시 정화한다. 이미지는 빼지 않는다. 배경 작업용이며 사용자의 저장과
     * 자리를 나누지 않는다.
     */
    SanitizedPost resanitize(String storedHtml);

    /**
     * 저장해 둔 본문을 읽는 하나뿐인 길. 저장한 규칙 버전이 지금과 같으면 그대로, 다르면 다시 정화한다.
     * 실패하면 예외이며 본문은 돌려주지 않는다.
     */
    SanitizedBody restore(String storedHtml, int storedVersion);

    /**
     * 화면에 낼 때 img의 src 끝에만 접근 값을 붙인다(설계 5.4). 해석기로 바꾸며 다른 것은 그대로다. 저장하지
     * 않는다.
     */
    String withImageQuery(SanitizedBody body, UnaryOperator<String> query);
}
