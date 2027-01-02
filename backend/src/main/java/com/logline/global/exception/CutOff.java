package com.logline.global.exception;

/** 보내던 응답을 서버가 일부러 끊었다는 요청 표시 */
public final class CutOff {

    public static final String ATTRIBUTE = CutOff.class.getName();

    private CutOff() {
    }
}
