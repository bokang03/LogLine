package com.logline.domain.post.dto.response;

import java.time.Instant;

public record PreviewLink(String url, Instant expiresAt) {
    @Override
    public String toString() {
        return "PreviewLink";
    }
}
