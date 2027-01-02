package com.logline.domain.reader.dto.response;

import java.util.List;

/** 목록의 카드 */
public record Card(String url, String title, String date, boolean publishedDate, List<String> tags, String summary,
        String image) {
}
