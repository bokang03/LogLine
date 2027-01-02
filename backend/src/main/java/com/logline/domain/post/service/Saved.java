package com.logline.domain.post.service;

import java.time.Instant;
import java.util.List;

/**
 * 저장 결과(설계 3.5). created는 이번 요청이 글을 만들었는지다. publishedAt, share, suspended는 발행의
 * 결과에만 쓴다. 다시 보낸 요청의 version은 처음 성공했을 때의 값이다.
 */
public record Saved(long id, long version, Instant savedAt, String bodyHtml, List<Removed> removed, boolean created,
        Instant publishedAt, Share share, boolean suspended) {

    public record Removed(String kind, String name, int count) {
    }

    @Override
    public String toString() {
        return "Saved[id=" + id + ", version=" + version + "]";
    }
}
