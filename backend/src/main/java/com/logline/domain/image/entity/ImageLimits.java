package com.logline.domain.image.entity;

/** 설계 5.1의 한도 */
public final class ImageLimits {

    public static final long MAX_PIXELS = 50_000_000L;
    public static final int MAX_SIDE = 20_000;
    /** 스캔이 여럿인 JPEG의 스캔 수×픽셀. 해독 시간이 이 값에 비례한다. */
    public static final long MAX_SCAN_PIXELS = 500_000_000L;
    public static final int OUTPUT_SIDE = 2_560;
    public static final int THUMB_SIDE = 480;
    public static final int GIF_FRAMES = 500;
    public static final long GIF_TOTAL_PIXELS = 300_000_000L;

    private ImageLimits() {
    }
}
