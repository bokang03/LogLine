package com.logline.domain.blog.dto.response;

import com.logline.domain.blog.repository.BlogQueries;

public record BlogView(String handle, String name, String intro, String theme, String url,
        BlogQueries.Suspension suspension) {
}
