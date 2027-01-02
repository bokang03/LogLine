package archfixture.post.application;

import archfixture.post.domain.BodySanitizer;

public class ShownBodies {

    public String of(BodySanitizer sanitizer) {
        return sanitizer.restore("", 1);
    }
}
