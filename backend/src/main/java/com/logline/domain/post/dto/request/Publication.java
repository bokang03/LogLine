package com.logline.domain.post.dto.request;

import com.logline.domain.post.service.ContentInput;

public record Publication(Long version, String publishKey, String visibility, ContentInput content) {
}
