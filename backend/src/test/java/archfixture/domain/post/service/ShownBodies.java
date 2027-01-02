package archfixture.domain.post.service;

import archfixture.domain.post.sanitizer.BodySanitizer;

public class ShownBodies {

    public String of(BodySanitizer sanitizer) {
        return sanitizer.restore("", 1);
    }
}
