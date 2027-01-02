package com.logline.domain.post.sanitizer;

import static com.logline.domain.post.sanitizer.Attacks.KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.domain.post.entity.Removal;
import com.logline.domain.post.entity.Removal.Kind;
import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.SanitizedPost;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OwaspBodySanitizerTest {

    private static final String OTHER = "BBBBBBBBBBBBBBBBBBBBBB";
    private static final String THIRD = "CCCCCCCCCCCCCCCCCCCCCC";

    private final OwaspBodySanitizer sanitizer = new OwaspBodySanitizer();

    private SanitizedPost sanitize(String html) {
        return sanitizer.sanitize(html, Set.of(KEY, THIRD));
    }

    private String html(String input) {
        return sanitize(input).body().html();
    }

    /** E2. 저장 결과에는 허용 목록 밖의 것이 없고, 다시 정화해도 같다. */
    @Test
    void attacksLeaveOnlyAllowedContent() {
        List<String> rejected = new ArrayList<>();
        for (String attack : Attacks.ALL) {
            String input = "<p>before</p>" + attack;
            try {
                String once = html(input);
                Allowed.assertOnlyAllowed(once, Set.of(KEY));
                assertThat(html(once)).as(attack).isEqualTo(once);
                assertThat(once).as(attack).contains("before").doesNotContain("<script", "javascript:alert");
            } catch (RuleViolation e) {
                assertThat(e.rule()).isEqualTo(Rule.SANITIZE_FAILED);
                rejected.add(attack);
            }
        }
        System.out.println("attacks=" + Attacks.ALL.size() + " rejected=" + rejected.size() + " " + rejected);
    }

    @Test
    void elementsThatAreRemovedTakeTheirContentWithThem() {
        for (String tag : List.of("script", "style", "svg", "math", "template", "iframe", "object", "noscript",
                "title")) {
            // svg, math 안의 <p>는 브라우저에서도 밖으로 빠져나오므로 그 안에서 쓰는 요소를 넣는다.
            String child = tag.equals("svg") ? "text" : tag.equals("math") ? "mi" : "p";
            String out = html("<p>a</p><" + tag + "><" + child + ">hidden-" + tag + "</" + child + "></" + tag
                    + "><p>z</p>");
            assertThat(out).as(tag).doesNotContain("hidden").contains("a", "z");
        }
        // 나머지 태그는 태그만 지우고 글자는 남긴다.
        assertThat(html("<font color=red><center>글자</center></font>")).isEqualTo("글자");
    }

    /** 4.1을 모두 쓴 정상 글은 지워지는 것이 없고 내용이 그대로다. */
    @Test
    void anOrdinaryPostUsingEverythingAllowedIsKeptAsItIs() {
        String input = "<h1>제목</h1><h2>둘</h2><h3>셋</h3><h4>넷</h4>\n"
                + "<p class=\"intro big-1_a\"><strong>s</strong><b>b</b><em>e</em><i>i</i><u>u</u><s>s</s><del>d</del>"
                + "<mark>m</mark><sub>2</sub><sup>2</sup><small>작게</small><br><span>span</span></p><hr>\n"
                + "<blockquote>인용</blockquote><pre><code>if (a &lt; b &amp;&amp; c) {{ x = \"y\"; }}\n  next</code></pre>\n"
                + "<ul><li>하나</li></ul><ol start=\"3\"><li>셋</li></ol>"
                + "<p><a href=\"https://example.com/a?x=1&amp;y=2\" title=\"t\" rel=\"noopener nofollow ugc\">링크</a>"
                + "<a href=\"mailto:a@example.com\" rel=\"noopener nofollow ugc\">메일</a></p>"
                + "<figure><img src=\"/i/" + KEY + "\" alt=\"설명 😀\" title=\"t\" width=\"640\" height=\"480\">"
                + "<figcaption>캡션</figcaption></figure>"
                + "<table><caption>표</caption><thead><tr><th colspan=\"2\">머리</th></tr></thead>"
                + "<tbody><tr><td rowspan=\"2\">1</td><td>2</td></tr></tbody><tfoot><tr><td>f</td></tr></tfoot></table>"
                + "<details open><summary>더 보기</summary><div>안</div></details>"
                + "<div style=\"color:#ff0000;background-color:yellow;text-align:center;font-size:12px;font-weight:bold;"
                + "font-style:italic;text-decoration:underline;line-height:1.5;letter-spacing:1px;padding:2px 4px;"
                + "padding-top:1px;padding-right:1px;padding-bottom:1px;padding-left:1px;border:1px solid #abc;"
                + "border-radius:4px;border-collapse:collapse;width:50%;max-width:100%;vertical-align:middle;"
                + "list-style-type:disc\">꾸밈</div>";

        SanitizedPost result = sanitize(input);

        assertThat(result.removed()).isEmpty();
        assertThat(result.body().html()).isEqualTo(input);
        assertThat(result.body().version()).isEqualTo(1);
        assertThat(result.imageKeys()).containsExactly(KEY);
    }

    /** E3. 태그, 속성, 일부만 지워진 style, 외부·남의 이미지가 모두 목록에 있다. */
    @Test
    void removedThingsAreListedByKindAndName() {
        SanitizedPost result = sanitize("<script>a</script><script>b</script><font>f</font>"
                + "<p onclick=x() id=a style=\"color:red;position:fixed;margin:-1px\">p</p>"
                + "<a href=\"javascript:x\">j</a>"
                + "<img src=\"https://secret.example/private?token=1\"><img src=\"/i/" + OTHER + "\">"
                + "<img src=\"/api/images/" + THIRD + "\"><img src=\"/i/" + KEY + "\"><img src=\"/i/" + THIRD + "\">");

        assertThat(result.removed()).containsExactlyInAnyOrder(
                new Removal(Kind.TAG, "script", 2), new Removal(Kind.TAG, "font", 1),
                new Removal(Kind.ATTRIBUTE, "onclick", 1), new Removal(Kind.ATTRIBUTE, "id", 1),
                new Removal(Kind.ATTRIBUTE, "href", 1), new Removal(Kind.STYLE, "position", 1),
                new Removal(Kind.STYLE, "margin", 1), new Removal(Kind.IMAGE, "EXTERNAL", 1),
                new Removal(Kind.IMAGE, "UNAVAILABLE", 1));
        assertThat(result.removed().toString()).doesNotContain("secret", OTHER);
        assertThat(result.imageKeys()).containsExactly(THIRD, KEY);
        assertThat(result.body().html()).contains("src=\"/i/" + THIRD + "\"").doesNotContain("/api/images", OTHER);
    }

    @Test
    void onlyOurOwnRelIsDroppedSilently() {
        assertThat(sanitize("<a href=\"https://a.test\" rel=\"nofollow\">a</a>").removed()).isEmpty();
        assertThat(sanitize("<a href=\"https://a.test\" rel=\"me\">a</a>").removed())
                .containsExactly(new Removal(Kind.ATTRIBUTE, "rel", 1));
    }

    /** 지시서 31의 다섯 가지. 값이 바뀌지 않고 저장된다. */
    @Test
    void backticksAndBracesInAttributesAreSavedUnchanged() {
        String image = "<img src=\"/i/" + KEY + "\" alt=\"";
        for (String input : List.of(image + "화면 `\">", image + "`npm run` 실행 화면\">", image + "{{f}}\">",
                image + "끝 공백 ` \">", image + "{\">",
                "<a href=\"https://a.com\" title=\"`git log` 설명\" rel=\"noopener nofollow ugc\">x</a>",
                "<a href=\"https://a.com/?q=`a`\" rel=\"noopener nofollow ugc\">x</a>")) {
            SanitizedPost result = sanitize(input);
            assertThat(result.body().html()).isEqualTo(input);
            assertThat(result.removed()).isEmpty();
            assertThat(html(result.body().html())).isEqualTo(input);
        }
    }

    /** 섞은 값이 alt, title, href에서 그대로 남는다. 주소의 빈칸 등은 %로 적힌다. */
    @Test
    void mixedAttributeValuesSurvive() {
        String[] atoms = {"`", "{{", "{", "}", "'", "\"", "&", "<", ">", "=", " ", "한글", "😀", "a", "&#96;", "\n"};
        Random random = new Random(31L);
        for (int i = 0; i < 3_000; i++) {
            StringBuilder made = new StringBuilder("v");
            for (int j = random.nextInt(8); j >= 0; j--) {
                made.append(atoms[random.nextInt(atoms.length)]);
            }
            String value = made.toString();
            var input = org.jsoup.Jsoup.parseBodyFragment(
                    "<img src=\"/i/" + KEY + "\"><a>x</a>").body();
            input.selectFirst("img").attr("alt", value).attr("title", value);
            String address = "https://a.test/?q=" + value.replace("\n", "").replace("&", "").replace("#", "");
            input.selectFirst("a").attr("title", value).attr("href", address);
            input.ownerDocument().outputSettings().prettyPrint(false);

            var saved = org.jsoup.Jsoup.parseBodyFragment(html(input.html())).body();

            assertThat(saved.selectFirst("img").attr("alt")).isEqualTo(value);
            assertThat(saved.selectFirst("img").attr("title")).isEqualTo(value);
            assertThat(saved.selectFirst("a").attr("title")).isEqualTo(value);
            assertThat(decoded(saved.selectFirst("a").attr("href"))).isEqualTo(address.strip());
        }
    }

    private static String decoded(String address) {
        return java.net.URLDecoder.decode(address.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    @Test
    void ordinaryContentIsNeverRefused() {
        for (String input : Allowed.ORDINARY) {
            String once = html(input);
            Allowed.assertOnlyAllowed(once, Set.of(KEY));
            assertThat(html(once)).as(input).isEqualTo(once);
        }
    }

    /** 주소의 길이는 %로 바꾼 뒤에 잰다. 넘으면 주소만 지우고 글은 저장한다. */
    @Test
    void aLinkThatGrowsPastTheLimitLosesOnlyItsAddress() {
        String start = "https://a.test/";
        SanitizedPost kept = sanitize("<a href=\"" + start + "a".repeat(2000 - start.length()) + "\">x</a>");
        assertThat(kept.body().html()).contains("href");
        SanitizedPost grown = sanitize("<p><a href=\"" + start + "a ".repeat(900) + "z\">x</a></p>");
        assertThat(grown.body().html()).isEqualTo("<p><a>x</a></p>");
        assertThat(grown.removed()).containsExactly(new Removal(Kind.ATTRIBUTE, "href", 1));
    }

    @Test
    void theRemovalListHasAtMostFiftyKindsAndShortNames() {
        StringBuilder input = new StringBuilder("<" + "x".repeat(500) + ">y</" + "x".repeat(500) + ">");
        for (int i = 0; i < 80; i++) {
            input.append("<p data-n").append(i).append("=1>a</p>");
        }
        List<Removal> removed = sanitize(input.toString()).removed();
        assertThat(removed).hasSize(50).allMatch(r -> r.name().length() <= 40);
    }

    @Test
    void imageKeysAreReadInOrderWithoutTheHiddenOnes() {
        assertThat(sanitizer.imageKeys("<img src=\"/api/images/" + THIRD + "\"><template><img src=\"/i/" + OTHER
                + "\"></template><img src=\"/i/" + KEY + "\"><img src=\"/i/" + THIRD + "\"><img src=//e.test/x>"))
                .containsExactly(THIRD, KEY);
    }

    @Test
    void searchTextKeepsWordsApartAndNormalizesHangul() {
        String decomposed = Normalizer.normalize("한글", Normalizer.Form.NFD);
        SanitizedPost result = sanitize("<h1>제목</h1><p>본문 " + decomposed + " <b>Ab</b>C</p><ul><li>하</li><li>나</li></ul>"
                + "<table><tr><td>가</td><td>나</td></tr></table>x<br>y&nbsp;&nbsp;z");
        assertThat(result.searchText()).isEqualTo("제목 본문 한글 abc 하 나 가 나 x y z");
        assertThat(result.summary()).isEqualTo("제목 본문 한글 AbC 하 나 가 나 x y z");
    }

    @Test
    void theSummaryIsNotCutInsideAnEmoji() {
        assertThat(sanitize("<p>" + "가".repeat(200) + "</p>").summary()).isEqualTo("가".repeat(150));
        assertThat(sanitize("<p>" + "a".repeat(149) + "😀tail</p>").summary()).isEqualTo("a".repeat(149) + "😀");
        String family = "👨‍👩‍👧‍👦";
        String summary = sanitize("<p>" + "a".repeat(147) + family + "tail</p>").summary();
        assertThat(summary).isEqualTo("a".repeat(147));
        assertThat(summary.codePointCount(0, summary.length())).isLessThanOrEqualTo(150);
    }

    /** U4. 512,000바이트까지 */
    @Test
    void theBodyIsAtMost512000Bytes() {
        assertThat(html("<p>" + "a".repeat(512_000 - 7) + "</p>").getBytes(StandardCharsets.UTF_8)).hasSize(512_000);
        assertRejected(Rule.BODY_TOO_LONG, () -> html("<p>" + "a".repeat(512_000 - 6) + "</p>"));
        assertRejected(Rule.BODY_TOO_LONG, () -> html("가".repeat(170_667)));
        assertThat(html("가".repeat(170_666))).hasSize(170_666);
        assertThat(new SanitizedBody("a".repeat(512_000), 1).html()).hasSize(512_000);
        assertRejected(Rule.BODY_TOO_LONG, () -> new SanitizedBody("a".repeat(512_001), 1));
        assertRejected(Rule.BODY_TOO_LONG, () -> new SanitizedBody("가".repeat(170_667), 1));
        assertRejected(Rule.INVALID_INPUT, () -> new SanitizedBody("a", 0));
        assertThat(new SanitizedBody("<p>secret</p>", 1).toString()).doesNotContain("secret");
    }

    @Test
    void emptyAndPlainBodiesWork() {
        assertThat(html("")).isEmpty();
        assertThat(html("그냥 글\r\n둘째 줄\0")).isEqualTo("그냥 글\n둘째 줄");
        assertThat(html("<pre>\n\n\ncode</pre>")).isEqualTo(html(html("<pre>\n\n\ncode</pre>")));
    }

    @Test
    void inputsThatWouldTakeLongAreRefusedBeforeWork() {
        String atLimit = "<br>".repeat(OwaspBodySanitizer.MAX_ANGLE_BRACKETS);
        assertThat(html(atLimit)).isNotEmpty();
        assertRejected(Rule.SANITIZE_FAILED, () -> html(atLimit + "<"));
        assertRejected(Rule.SANITIZE_FAILED, () -> sanitizer.imageKeys(atLimit + "<"));
        assertRejected(Rule.SANITIZE_FAILED, () -> html("a".repeat(OwaspBodySanitizer.MAX_INPUT_CHARS + 1)));
    }

    /** 지시서 2.4. 2MB 입력과 한도 바로 아래의 입력이 3초 안에 끝난다. */
    @Test
    void measuredWorstCases() {
        int limit = OwaspBodySanitizer.MAX_ANGLE_BRACKETS;
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put("2MB nesting", "<div>".repeat(419_000));
        inputs.put("2MB elements", "<p>a</p>".repeat(262_000));
        inputs.put("2MB attributes", "<p " + "a=1 ".repeat(524_000) + ">x</p>");
        inputs.put("2MB styles", "<p style=\"" + "color:red;".repeat(209_000) + "\">x</p>");
        inputs.put("2MB unclosed", "<a ".repeat(699_000));
        inputs.put("2MB entities", "&amp;".repeat(419_000));
        inputs.put("2MB named entities", "&CounterClockwiseContourIntegral;".repeat(63_000));
        inputs.put("2MB attribute value", "<a href=\"https://" + "x".repeat(2_000_000) + "\">x</a>");
        inputs.put("2MB one style value", "<p style=\"width:" + "1".repeat(2_000_000) + "px\">x</p>");
        inputs.put("limit li", "<ul><li>".repeat(limit / 2));
        inputs.put("limit table", "<table><td>".repeat(limit / 2));
        inputs.put("limit links", "<a><div>".repeat(limit / 2));
        inputs.put("limit misnest", "<b><i></b></i>".repeat(limit / 4));
        inputs.put("limit nesting", "<span>".repeat(limit));
        inputs.put("limit reopen", reopening(limit / 4));
        inputs.put("limit with text", ("<i>" + "&amp;".repeat(6)).repeat(limit));
        inputs.forEach((name, input) -> {
            long started = System.nanoTime();
            String outcome;
            try {
                outcome = "ok " + html(input).length();
            } catch (RuleViolation e) {
                outcome = e.rule().name();
            }
            long millis = (System.nanoTime() - started) / 1_000_000;
            System.out.println("measure " + name + " chars=" + input.length() + " " + millis + "ms " + outcome);
            assertThat(millis).as(name).isLessThan(3_500);
        });
    }

    private static String reopening(int pairs) {
        StringBuilder input = new StringBuilder();
        for (int i = 0; i < pairs; i++) {
            input.append("<p><b class=c").append(i).append("></p>");
        }
        return input.toString();
    }

    /** 정해진 씨앗의 무작위 HTML. 받은 결과는 모두 허용 목록 안이고 다시 정화해도 같다. */
    @Test
    void randomDocumentsNeverLeaveAnythingOutsideTheAllowList() {
        Random random = new Random(20270101L);
        int accepted = 0;
        int rejected = 0;
        String example = null;
        long started = System.nanoTime();
        while (accepted + rejected < 20_000 && System.nanoTime() - started < 40_000_000_000L) {
            String input = Fuzz.document(random);
            try {
                String once = html(input);
                Allowed.assertOnlyAllowed(once, Set.of(KEY));
                assertThat(html(once)).as(input).isEqualTo(once);
                accepted++;
            } catch (RuleViolation e) {
                assertThat(e.rule()).isEqualTo(Rule.SANITIZE_FAILED);
                rejected++;
                if (example == null || input.length() < example.length()) {
                    example = input;
                }
            }
        }
        System.out.println("random accepted=" + accepted + " rejected=" + rejected + " shortest rejected="
                + String.valueOf(example).replace("\n", "\\n"));
        assertThat(accepted).isGreaterThan(5_000);
        // 거부는 안전하지만 사용자의 글을 잃게 한다. 이 씨앗에서는 하나도 없어야 한다.
        assertThat(rejected).as(String.valueOf(example)).isZero();
    }

    /** 태그를 아무렇게나 겹쳐 쓴 글도 저장이 거부되지 않는다. */
    @Test
    void oddlyNestedButClosedDocumentsAreNeverRefused() {
        String[] tags = ("p h1 h4 div span a b em blockquote pre code ul ol li figure figcaption table caption "
                + "thead tbody tr th td details summary font center").split(" ");
        String[] words = {"글", " ", "\n", "`", "{{", "{", "&lt;", "&#10;", "&#13;", "😀", "<br>", "<hr>"};
        Random random = new Random(3131L);
        for (int i = 0; i < 20_000; i++) {
            StringBuilder input = new StringBuilder();
            nest(input, tags, words, random, 0);
            String once = html(input.toString());
            assertThat(html(once)).as(input.toString()).isEqualTo(once);
        }
    }

    private static void nest(StringBuilder out, String[] tags, String[] words, Random random, int depth) {
        for (int i = random.nextInt(4); i >= 0; i--) {
            if (depth < 5 && random.nextBoolean()) {
                String tag = tags[random.nextInt(tags.length)];
                out.append('<').append(tag).append(tag.equals("a") ? " href=\"https://a.test\"" : "").append('>');
                nest(out, tags, words, random, depth + 1);
                out.append("</").append(tag).append('>');
            } else {
                out.append(words[random.nextInt(words.length)]);
            }
        }
    }

    /** 결정기록 2027-01-01. 브라우저와 편집기가 적는 색이 사라지지 않는다. */
    @Test
    void rgbColorsBecomeHex() {
        SanitizedPost result = sanitize("<p style=\"color: rgb(255, 0, 0); background-color:RGBA(0,128,0,1)\">a</p>"
                + "<div style=\"border: 1px solid rgb(17 34 51 / 100%)\">b</div>"
                + "<span style=\"color:rgb(100%,0%,50%)\">c</span>");

        assertThat(result.removed()).isEmpty();
        assertThat(result.body().html())
                .contains("color:#ff0000", "background-color:#008000", "border:1px solid #112233", "color:#ff0080")
                .doesNotContainIgnoringCase("rgb");
        assertThat(html(result.body().html())).isEqualTo(result.body().html());
    }

    @Test
    void translucentColorsAreRemovedAndReported() {
        SanitizedPost result = sanitize("<p style=\"color:rgba(0,0,0,0.5);text-align:center\">a</p>"
                + "<div style=\"border:1px solid rgba(0,0,0,.5)\">b</div>"
                + "<span style=\"background-color:rgb(0 0 0 / 40%)\">c</span>");

        assertThat(result.removed()).containsExactlyInAnyOrder(new Removal(Kind.STYLE, "color", 1),
                new Removal(Kind.STYLE, "border", 1), new Removal(Kind.STYLE, "background-color", 1));
        assertThat(result.body().html()).contains("text-align:center", "border:1px solid\"")
                .doesNotContain("rgb", "color:");
        assertThat(html(result.body().html())).isEqualTo(result.body().html());
    }

    /** 정화기는 border에서 알 수 없는 색만 빼고 알려 주지 않는다. */
    @Test
    void aColorDroppedFromBorderIsReported() {
        SanitizedPost result = sanitize("<div style=\"border:1px solid hsl(0,100%,50%)\">b</div>");

        assertThat(result.body().html()).doesNotContain("hsl");
        assertThat(result.removed()).containsExactly(new Removal(Kind.STYLE, "border", 1));
    }

    /** 한 회원은 한 자리만 쓰고, 배경 작업은 사용자의 자리를 쓰지 않는다(설계 4.2). */
    @Test
    void oneMemberTakesOneTurnAndTheBackgroundJobTakesNone() throws Exception {
        try (var mine = sanitizer.turns.acquire(1)) {
            assertRejected(Rule.BUSY, () -> sanitizer.sanitize(1, "<p>a</p>", Set.of()));
            assertRejected(Rule.BUSY, () -> sanitizer.imageKeys(1, "<p>a</p>"));
            assertThat(sanitizer.sanitize(2, "<p>a</p>", Set.of()).body().html()).isEqualTo("<p>a</p>");
            try (var other = sanitizer.turns.acquire(2)) {
                assertThat(sanitizer.resanitize("<p>b</p>").body().html()).isEqualTo("<p>b</p>");
            }
        }
        sanitizer.background.acquire();
        try {
            assertThat(sanitizer.sanitize(1, "<p>a</p>", Set.of()).body().html()).isEqualTo("<p>a</p>");
        } finally {
            sanitizer.background.release();
        }
    }

    private static void assertRejected(Rule rule, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(RuleViolation.class,
                e -> assertThat(e.rule()).isEqualTo(rule));
    }
}
