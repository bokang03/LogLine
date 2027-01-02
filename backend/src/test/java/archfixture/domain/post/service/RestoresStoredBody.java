package archfixture.domain.post.service;

import archfixture.domain.post.sanitizer.BodySanitizer;

/** 어기는 예: 손으로 만든 문자열을 정화 타입으로 바꾼다. */
class RestoresStoredBody {

    String read(BodySanitizer sanitizer) {
        return sanitizer.restore("<p>", 1);
    }
}
