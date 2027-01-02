package com.logline.domain.image.api;

import java.nio.file.Path;
import java.util.Optional;

/** 방문자에게 보낼 이미지를 임시 파일로 받는다(설계 5.4). 볼 수 있는지는 부르는 쪽이 먼저 확인한다. */
public interface ImageDownloads {

    /**
     * 저장소에서 끝까지 읽고 저장소 연결을 놓은 뒤 돌려준다. 파일은 부른 쪽이 지운다. 저장소에 없으면 빈 값.
     */
    Optional<Path> download(String imageKey, boolean thumb);
}
