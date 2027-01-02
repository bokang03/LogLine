package com.logline.domain.post.entity;

/**
 * DB에서 읽은 본문과 그것을 정화한 규칙 버전. post의 저장소 구현(Jdbc…)만 만든다(구조 검사 A1). 이 안의
 * HTML은 화면에 바로 내지 않고 ShownBodies를 거친다(설계 4.2).
 */
public record StoredBody(long postId, String html, int version) {

    /** 본문은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "StoredBody[postId=" + postId + ", version=" + version + ", length=" + html.length() + "]";
    }
}
