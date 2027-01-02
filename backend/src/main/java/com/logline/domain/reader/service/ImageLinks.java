package com.logline.domain.reader.service;

import com.logline.global.security.Signatures;
import org.springframework.stereotype.Component;

/** 링크 공유 글의 이미지 서명(설계 5.4). 토큰이 바뀌면 이미지 주소도 그 순간 무효다. */
@Component
public class ImageLinks {

    private static final String PURPOSE = "image";

    private final Signatures signatures;

    ImageLinks(Signatures signatures) {
        this.signatures = signatures;
    }

    public String query(String imageKey, long postId, String shareToken) {
        return "p=" + postId + "&k=" + signatures.sign(PURPOSE, imageKey, Long.toString(postId), shareToken);
    }

    public boolean matches(String signature, String imageKey, long postId, String shareToken) {
        return signatures.matches(signature, PURPOSE, imageKey, Long.toString(postId), shareToken);
    }
}
