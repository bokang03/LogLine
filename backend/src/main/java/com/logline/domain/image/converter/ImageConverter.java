package com.logline.domain.image.converter;

import com.logline.domain.image.enums.ImageType;
import java.io.IOException;
import java.nio.file.Path;

/** 올린 파일을 새 파일로 다시 만든다. 거절할 파일은 RuleViolation을 던진다. */
public interface ImageConverter {

    enum Source { JPEG, PNG, WEBP, GIF }

    record Inspected(Path file, Source format, int width, int height) {
    }

    record Converted(ImageType type, int width, int height, Path main, Path thumb) {
    }

    /** 해독하지 않고 형식과 크기만 읽는다. */
    Inspected inspect(Path file);

    /** directory에 결과를 만든다. 결과를 쓰지 못하면 IOException. */
    Converted convert(Inspected image, Path directory) throws IOException;
}
