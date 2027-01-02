package com.logline.domain.post.dto.request;

import com.logline.domain.post.service.ContentInput;

public record Create(String clientKey, ContentInput content) {
}
