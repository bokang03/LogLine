package com.logline.domain.post.dto.request;

import com.logline.domain.post.service.ContentInput;

public record Draft(Long version, ContentInput content) {
}
