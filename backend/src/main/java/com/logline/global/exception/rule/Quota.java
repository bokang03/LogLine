package com.logline.global.exception.rule;

/** 한 사람이 쓸 수 있는 용량(설계 5.2). 계정 화면과 이미지 올리기가 같은 값을 쓴다. */
public final class Quota {

    public static final long IMAGE_BYTES = 1L << 30;

    private Quota() {
    }
}
