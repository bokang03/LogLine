package com.logline.domain.image.dto.response;

public record Uploaded(String imageKey, String src, int width, int height, long usedBytes, long quotaBytes) {
}
