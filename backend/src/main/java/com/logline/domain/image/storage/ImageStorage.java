package com.logline.domain.image.storage;

import java.io.InputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** 이미지 파일을 두는 곳. DB 트랜잭션 안에서 부르면 예외다(설계 1.8). 실패는 StorageFailure. */
public interface ImageStorage {

    record Content(InputStream stream, long length) {
    }

    record StoredFile(String name, Instant modified) {
    }

    void write(String name, Path file, String contentType);

    /** 파일이 없으면 빈 값. */
    Optional<Content> read(String name);

    /** 없는 파일을 지우는 것은 성공이다. */
    void delete(String name);

    /** images/ 아래의 모든 파일. */
    List<StoredFile> list();
}
