package com.logline.domain.post.service;

import java.util.List;

/** 요청의 글 내용(설계 3.5). 아직 확인하지 않은 값이다. */
public record ContentInput(String mode, String title, String bodyHtml, List<String> tags, String eventDate,
        String coverImageKey) {

    /** 본문과 제목은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "ContentInput";
    }
}
