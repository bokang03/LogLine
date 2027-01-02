package com.logline.domain.post.sanitizer;

import static com.logline.domain.post.sanitizer.Attacks.KEY;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.domain.post.entity.SanitizedBody;
import com.logline.global.exception.rule.RuleViolation;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.junit.jupiter.api.Test;

/** 화면에 낼 때 이미지 주소에 접근 값을 붙여도 img의 src 말고는 아무것도 달라지지 않는다. */
class ImageQueryTest {

    private static final String QUERY = "p=12&k=abcDEF_-0123456789abcd";

    @Test
    void onlyImageSourcesChange() {
        OwaspBodySanitizer sanitizer = new OwaspBodySanitizer();
        List<String> inputs = new ArrayList<>(Attacks.ALL);
        Random random = new Random(99L);
        for (int i = 0; i < 2_000; i++) {
            inputs.add(Fuzz.document(random));
        }
        inputs.add("<p>글에 적은 src=\"/i/" + KEY + "\"는 그대로</p><img src=\"/i/" + KEY + "\" alt='/i/" + KEY
                + "'><a href=\"https://example.test/i/" + KEY + "\">x</a>");
        int images = 0;
        for (String input : inputs) {
            SanitizedBody body;
            try {
                body = sanitizer.sanitize(input, Set.of(KEY)).body();
            } catch (RuleViolation rejected) {
                continue;
            }
            String shown = sanitizer.withImageQuery(body, key -> QUERY);
            var document = Jsoup.parseBodyFragment(shown);
            document.outputSettings().prettyPrint(false);
            for (Element image : document.select("img")) {
                assertThat(image.attr("src")).isEqualTo("/i/" + KEY + "?" + QUERY);
                image.attr("src", "/i/" + KEY);
                images++;
            }
            assertThat(document.body().html()).isEqualTo(body.html());
            assertThat(sanitizer.withImageQuery(body, key -> null)).isEqualTo(body.html());
        }
        assertThat(images).isPositive();
    }
}
