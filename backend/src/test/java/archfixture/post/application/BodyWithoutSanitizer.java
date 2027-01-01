package archfixture.post.application;

import archfixture.post.domain.SanitizedBody;

/** 정화기를 거치지 않고 만든다. */
public class BodyWithoutSanitizer {

    SanitizedBody direct(String html) {
        return new SanitizedBody(html);
    }
}
