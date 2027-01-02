package com.logline.domain.post.repository;

import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.SanitizedPost;
import java.util.Collection;
import java.util.List;

/** 옛 규칙으로 저장된 본문(설계 4.2). 발행본과 임시저장이 따로다. */
public interface StaleBodies {

    record StaleBody(long postId, long blogId, String html) {
    }

    /** 버전이 currentVersion보다 낮은 것을 글 번호 순으로. skip의 글은 뺀다. */
    List<StaleBody> published(int currentVersion, Collection<Long> skip, int limit);

    List<StaleBody> drafts(int currentVersion, Collection<Long> skip, int limit);

    /** 읽은 뒤 본문이 바뀌지 않은 경우에만 저장한다. 블로그를 잠근 트랜잭션 안에서 부른다. */
    boolean replacePublished(StaleBody read, SanitizedPost result);

    boolean replaceDraft(StaleBody read, SanitizedBody body);
}
