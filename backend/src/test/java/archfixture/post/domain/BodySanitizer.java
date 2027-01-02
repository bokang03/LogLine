package archfixture.post.domain;

public interface BodySanitizer {
    String restore(String html, int version);
}
