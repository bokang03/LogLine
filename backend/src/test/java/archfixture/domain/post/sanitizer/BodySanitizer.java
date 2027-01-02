package archfixture.domain.post.sanitizer;

public interface BodySanitizer {
    String restore(String html, int version);
}
