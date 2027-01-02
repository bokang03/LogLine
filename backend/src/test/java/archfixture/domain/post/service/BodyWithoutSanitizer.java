package archfixture.domain.post.service;

import archfixture.domain.post.entity.SanitizedBody;

/** 정화기를 거치지 않고 만든다. */
public class BodyWithoutSanitizer {

    SanitizedBody direct(String html) {
        return new SanitizedBody(html);
    }
}
