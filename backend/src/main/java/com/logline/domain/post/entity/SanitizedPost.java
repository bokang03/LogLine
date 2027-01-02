package com.logline.domain.post.entity;

import java.util.List;

/**
 * 본문 하나를 정화한 결과. searchText는 NFC와 소문자, summary는 앞 150자, imageKeys는 본문에 나온 순서다.
 */
public record SanitizedPost(SanitizedBody body, String searchText, String summary, List<String> imageKeys,
        List<Removal> removed) {
}
