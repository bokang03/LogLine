package com.logline.domain.post.dto.response;

public record ShareState(String visibility, String url) {
    @Override
    public String toString() {
        return "ShareState[" + visibility + "]";
    }
}
