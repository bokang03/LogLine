package com.logline.domain.image.enums;

/** 저장하는 형식. WebP는 JPEG나 PNG로 바꿔 저장한다(설계 5.1). */
public enum ImageType {
    JPEG("image/jpeg"),
    PNG("image/png"),
    GIF("image/gif");

    private final String contentType;

    ImageType(String contentType) {
        this.contentType = contentType;
    }

    public String contentType() {
        return contentType;
    }
}
