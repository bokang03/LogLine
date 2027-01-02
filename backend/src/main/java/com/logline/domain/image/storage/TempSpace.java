package com.logline.domain.image.storage;

/** 임시 파일을 둘 곳의 남은 공간 */
public interface TempSpace {

    long usableBytes();
}
