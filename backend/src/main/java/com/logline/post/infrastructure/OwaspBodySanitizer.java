package com.logline.post.infrastructure;

import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import com.logline.post.domain.BodySanitizer;
import com.logline.post.domain.Removal;
import com.logline.post.domain.SanitizedBody;
import com.logline.post.domain.SanitizedPost;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.text.Normalizer;
import com.logline.common.work.ConversionTurns;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.regex.MatchResult;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;
import org.owasp.html.CssSchema;
import org.owasp.html.HtmlChangeListener;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * OWASP Java HTML Sanitizer와 jsoup으로 정화한다(설계 4.2). 순서는 이렇다.
 * 1) jsoup으로 읽어 안의 내용까지 지울 요소와 쓸 수 없는 이미지를 뺀다.
 * 2) OWASP 허용 목록을 적용한다. 안전을 보장하는 것은 이 단계다.
 * 3) jsoup으로 다시 써서 주석을 지운다.
 * 4) 같은 1~3을 한 번 더 해서 달라지면 버린다.
 */
@Component
class OwaspBodySanitizer implements BodySanitizer {

    /** 4.1의 허용 목록이나 처리 방법을 바꾸면 올린다. */
    static final int VERSION = 1;
    /** 요청 한도(2MB)와 같다. */
    static final int MAX_INPUT_CHARS = 2 * 1024 * 1024;
    /** 해석 시간은 태그 수에 비례한다. 태그는 모두 여는 꺾쇠로 시작하므로 그 수를 센다. */
    static final int MAX_ANGLE_BRACKETS = 60_000;
    private static final long TIME_LIMIT_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final int CONCURRENT = 2;
    private static final long TURN_WAIT_SECONDS = 5;
    private static final int MAX_REMOVAL_KINDS = 50;
    private static final int MAX_NAME = 40;
    private static final int SUMMARY_LENGTH = 150;

    private static final String KEY = "[A-Za-z0-9_-]{22}";
    private static final Pattern IMAGE_SOURCE = Pattern.compile("(?:/i/|/api/images/)(" + KEY + ")");
    private static final Pattern STORED_SOURCE = Pattern.compile("/i/(" + KEY + ")");
    private static final Pattern LINK = Pattern.compile("(?is)(?:https?://|mailto:).*");
    private static final Pattern BRACE_GUARD = Pattern.compile("\\{\u200B(?=\\{|\\z)");
    private static final int MAX_LINK = 2000;
    private static final String NUMBER = "((?:\\d{1,3}(?:\\.\\d{1,10})?|\\.\\d{1,10})%?)";
    private static final Pattern RGB = Pattern.compile("(?i)(?<![a-z-])rgba?\\(\\s{0,10}" + NUMBER
            + "\\s{0,10}[,\\s]\\s{0,10}" + NUMBER + "\\s{0,10}[,\\s]\\s{0,10}" + NUMBER
            + "(?:\\s{0,10}[,/]\\s{0,10}" + NUMBER + ")?\\s{0,10}\\)");
    private static final Pattern PROPERTY = Pattern.compile("[a-z-]{1,40}");
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");

    private static final Set<String> OWN_RELS = Set.of("noopener", "nofollow", "ugc");
    /** 안의 내용까지 지우는 요소 */
    private static final Set<String> DROPPED = Set.of("script", "style", "svg", "math", "template", "iframe",
            "object", "noscript", "title");
    private static final Set<String> BLOCKS = Set.of("p", "br", "hr", "h1", "h2", "h3", "h4", "blockquote", "pre",
            "ul", "ol", "li", "img", "figure", "figcaption", "table", "caption", "thead", "tbody", "tfoot", "tr",
            "th", "td", "div", "details", "summary");

    private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
            .allowElements("p", "br", "hr", "h1", "h2", "h3", "h4", "strong", "b", "em", "i", "u", "s", "del",
                    "mark", "sub", "sup", "small", "blockquote", "pre", "code", "ul", "ol", "li", "a", "img",
                    "figure", "figcaption", "table", "caption", "thead", "tbody", "tfoot", "tr", "th", "td", "div",
                    "span", "details", "summary")
            .allowWithoutAttributes("a", "span")
            .disallowTextIn(DROPPED.toArray(String[]::new))
            .allowAttributes("class").matching(Pattern.compile("[A-Za-z0-9_\\- ]{0,200}")).globally()
            .allowAttributes("href").matching(LINK).onElements("a")
            .allowUrlProtocols("http", "https", "mailto")
            .requireRelsOnLinks("noopener", "nofollow", "ugc")
            .allowAttributes("title").onElements("a", "img")
            .allowAttributes("src").matching(STORED_SOURCE).onElements("img")
            .allowAttributes("alt").onElements("img")
            .allowAttributes("width", "height").matching(Pattern.compile("[0-9]{1,4}")).onElements("img")
            .allowAttributes("colspan", "rowspan").matching(Pattern.compile("[0-9]{1,2}")).onElements("td", "th")
            .allowAttributes("start").matching(Pattern.compile("[0-9]{1,4}")).onElements("ol")
            .allowAttributes("open").onElements("details")
            .allowStyling(CssSchema.withProperties(List.of("color", "background-color", "text-align", "font-size",
                    "font-weight", "font-style", "text-decoration", "line-height", "letter-spacing", "padding",
                    "padding-top", "padding-right", "padding-bottom", "padding-left", "border", "border-radius",
                    "border-collapse", "width", "max-width", "vertical-align", "list-style-type")))
            .toFactory();

    /** 사용자가 기다리는 계산의 차례 */
    final ConversionTurns turns = new ConversionTurns(CONCURRENT, TimeUnit.SECONDS.toMillis(TURN_WAIT_SECONDS));
    /** 배경 작업의 차례. 사용자의 자리를 쓰지 않아 저장이 배경 작업을 기다리지 않는다. */
    final Semaphore background = new Semaphore(1, true);

    @Override
    public int version() {
        return VERSION;
    }

    @Override
    public List<String> imageKeys(String html) {
        return imageKeys(turns::acquireShared, html);
    }

    @Override
    public List<String> imageKeys(long memberId, String html) {
        return imageKeys(() -> turns.acquire(memberId), html);
    }

    private List<String> imageKeys(Waiting turn, String html) {
        requireSmallEnough(html);
        return computing(turn, () -> keys(parse(normalized(html))));
    }

    @Override
    public SanitizedPost sanitize(String html, Set<String> usableImages) {
        return sanitize(turns::acquireShared, html, usableImages);
    }

    @Override
    public SanitizedPost sanitize(long memberId, String html, Set<String> usableImages) {
        return sanitize(() -> turns.acquire(memberId), html, usableImages);
    }

    private SanitizedPost sanitize(Waiting turn, String html, Set<String> usableImages) {
        requireSmallEnough(html);
        return computing(turn, () -> {
            Removals removals = new Removals();
            SanitizedPost result = verified(normalized(html), usableImages, removals);
            // 저장한 것을 다시 저장할 수 있어야 한다.
            requireSmallEnough(result.body().html());
            return result;
        });
    }

    @Override
    public SanitizedPost resanitize(String storedHtml) {
        return computing(() -> {
            if (!background.tryAcquire(TURN_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return null;
            }
            return background::release;
        }, () -> again(storedHtml));
    }

    private static SanitizedPost again(String storedHtml) {
        String html = normalized(storedHtml);
        return verified(html, Set.copyOf(keys(parse(html))), new Removals());
    }

    @Override
    public SanitizedBody restore(String storedHtml, int storedVersion) {
        if (storedVersion == VERSION) {
            return new SanitizedBody(storedHtml, VERSION);
        }
        // 읽는 사람이 기다리므로 사용자의 자리에서 계산한다.
        return computing(turns::acquireShared, () -> again(storedHtml)).body();
    }

    private interface Waiting {
        /** 차례를 얻지 못하면 null */
        ConversionTurns.Turn get() throws InterruptedException;
    }

    /** 트랜잭션 밖에서, 차례를 얻은 뒤에 계산한다. 어떤 실패도 저장 거부가 된다. */
    private static <T> T computing(Waiting waiting, Supplier<T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("sanitizer must not be called inside a database transaction");
        }
        ConversionTurns.Turn turn;
        try {
            turn = waiting.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuleViolation(Rule.BUSY);
        }
        if (turn == null) {
            throw new RuleViolation(Rule.BUSY);
        }
        long started = System.nanoTime();
        try (turn) {
            T result = work.get();
            // 계산 중인 스레드는 멈출 수 없다. 오래 걸릴 입력은 앞에서 거르고, 넘었으면 결과를 버린다.
            if (System.nanoTime() - started > TIME_LIMIT_NANOS) {
                throw new RuleViolation(Rule.SANITIZE_FAILED);
            }
            return result;
        } catch (RuleViolation e) {
            throw e;
        } catch (RuntimeException | StackOverflowError | OutOfMemoryError e) {
            throw new RuleViolation(Rule.SANITIZE_FAILED);
        }
    }

    private static void requireSmallEnough(String html) {
        if (html.length() > MAX_INPUT_CHARS) {
            throw RuleViolation.atLimit(Rule.SANITIZE_FAILED);
        }
        int brackets = 0;
        for (int at = html.indexOf('<'); at >= 0; at = html.indexOf('<', at + 1)) {
            if (++brackets > MAX_ANGLE_BRACKETS) {
                throw RuleViolation.atLimit(Rule.SANITIZE_FAILED);
            }
        }
    }

    private static String normalized(String html) {
        return html.replace("\0", "").replace("\r\n", "\n").replace('\r', '\n');
    }

    private static SanitizedPost verified(String html, Set<String> usable, Removals removals) {
        String cleaned = clean(html, usable, removals);
        // 크기를 먼저 봐서 두 번째 정화의 입력을 묶는다.
        SanitizedBody body = new SanitizedBody(cleaned, VERSION);
        // 저장할 문자열 그대로를 다시 정화해 같아야 한다.
        if (!clean(cleaned, usable, new Removals()).equals(cleaned)) {
            throw new RuleViolation(Rule.SANITIZE_FAILED);
        }
        Document result = parse(cleaned);
        List<String> images = new ArrayList<>();
        for (Element image : result.select("img")) {
            Matcher source = STORED_SOURCE.matcher(image.attr("src"));
            if (!source.matches() || !usable.contains(source.group(1))) {
                throw new RuleViolation(Rule.SANITIZE_FAILED);
            }
            if (!images.contains(source.group(1))) {
                images.add(source.group(1));
            }
        }
        String text = text(result);
        return new SanitizedPost(body, text.toLowerCase(Locale.ROOT), summary(text), List.copyOf(images),
                removals.list());
    }

    private static String clean(String html, Set<String> usable, Removals removals) {
        Document input = parse(html);
        for (Element element : input.body().select("*")) {
            if (DROPPED.contains(element.normalName())) {
                removals.add(Removal.Kind.TAG, element.normalName(), 1);
                element.remove();
            } else if (element.normalName().equals("a")) {
                // 서버가 붙인 rel은 다시 저장할 때 지운 것으로 알리지 않는다.
                if (OWN_RELS.containsAll(List.of(element.attr("rel").split(" ")))) {
                    element.removeAttr("rel");
                }
            } else if (element.normalName().equals("img")) {
                Matcher source = IMAGE_SOURCE.matcher(element.attr("src"));
                if (source.matches() && usable.contains(source.group(1))) {
                    element.attr("src", "/i/" + source.group(1));
                } else {
                    // 주소는 담지 않는다.
                    removals.add(Removal.Kind.IMAGE, source.matches() ? "UNAVAILABLE" : "EXTERNAL", 1);
                    element.remove();
                }
            }
        }
        hexColors(input, removals);
        Map<String, Integer> declared = declarations(input);
        int borderParts = borderParts(input);
        String allowed = POLICY.sanitize(input.body().html(), removals, null);
        if (allowed.length() > 8 * SanitizedBody.MAX_BYTES) {
            throw new RuleViolation(Rule.BODY_TOO_LONG);
        }
        Document output = parse(allowed);
        output.body().nodeStream().filter(Comment.class::isInstance).toList().forEach(Node::remove);
        undoRendererAdditions(output);
        limitLinks(output, removals);
        // 정화기는 일부 속성만 지운 것을 알려 주지 않는다(설계 4.2의 3).
        Map<String, Integer> kept = declarations(output);
        declared.forEach((property, count) -> removals.add(Removal.Kind.STYLE, property,
                count - kept.getOrDefault(property, 0)));
        // 선언은 남고 그 안의 색 같은 일부만 빠지는 경우
        if (kept.getOrDefault("border", 0).equals(declared.getOrDefault("border", 0))
                && borderParts(output) < borderParts) {
            removals.add(Removal.Kind.STYLE, "border", 1);
        }
        return output.body().html();
    }

    /**
     * 편집기와 브라우저가 적는 rgb(), 불투명한 rgba()를 #rrggbb로 바꾼다. OWASP가 지우기 때문이다. 반투명한
     * 색은 지우고 알린다. border처럼 다른 값과 함께 쓰면 색만 지운다.
     */
    private static void hexColors(Document input, Removals removals) {
        for (Element element : input.body().select("[style]")) {
            String style = element.attr("style");
            if (!RGB.matcher(style).find()) {
                continue;
            }
            List<String> declarations = new ArrayList<>();
            for (String declaration : style.split(";")) {
                int colon = declaration.indexOf(':');
                boolean[] translucent = new boolean[1];
                String value = RGB.matcher(declaration.substring(colon + 1)).replaceAll(color -> {
                    String hex = hex(color);
                    translucent[0] |= hex.isEmpty();
                    return hex;
                });
                if (translucent[0]) {
                    String property = declaration.substring(0, Math.max(colon, 0)).strip().toLowerCase(Locale.ROOT);
                    removals.add(Removal.Kind.STYLE, PROPERTY.matcher(property).matches() ? property : "other", 1);
                    if (!property.startsWith("border") || value.isBlank()) {
                        continue;
                    }
                }
                declarations.add(declaration.substring(0, colon + 1) + value);
            }
            if (declarations.isEmpty()) {
                element.removeAttr("style");
            } else {
                element.attr("style", String.join(";", declarations));
            }
        }
    }

    /** 반투명하면 빈 글. 범위를 벗어난 값은 브라우저처럼 자른다. */
    private static String hex(MatchResult color) {
        String alpha = color.group(4);
        if (alpha != null && amount(alpha, 1) < 1) {
            return "";
        }
        StringBuilder hex = new StringBuilder("#");
        for (int part = 1; part <= 3; part++) {
            long value = Math.clamp(Math.round(amount(color.group(part), 255)), 0, 255);
            hex.append(HexFormat.of().toHexDigits((byte) value));
        }
        return hex.toString();
    }

    private static double amount(String text, double full) {
        return text.endsWith("%")
                ? Double.parseDouble(text.substring(0, text.length() - 1)) * full / 100
                : Double.parseDouble(text);
    }

    private static int borderParts(Document document) {
        int parts = 0;
        for (Element element : document.body().select("[style]")) {
            for (String declaration : element.attr("style").split(";")) {
                int colon = declaration.indexOf(':');
                if (colon > 0 && declaration.substring(0, colon).strip().equalsIgnoreCase("border")) {
                    parts += SPACES.split(declaration.substring(colon + 1).strip()).length;
                }
            }
        }
        return parts;
    }

    /**
     * OWASP의 출력기는 옛 브라우저와 화면 틀을 위해 속성 값에 글자를 덧붙인다. 백틱이 있으면 끝에 공백
     * 하나, 뒤에 {가 오거나 값 끝에 있는 { 뒤에는 U+200B다. 그대로 두면 정화할 때마다 값이 달라지므로 같은
     * 규칙으로 그것만 뗀다. 블로그 화면은 스크립트를 실행하지 않고 속성은 큰따옴표로 적어 필요하지 않다.
     */
    private static void undoRendererAdditions(Document output) {
        for (Element element : output.body().select("*")) {
            for (Attribute attribute : element.attributes()) {
                String value = attribute.getValue();
                if (value.indexOf('`') >= 0 && value.endsWith(" ")) {
                    value = value.substring(0, value.length() - 1);
                }
                value = BRACE_GUARD.matcher(value).replaceAll("{");
                if (!value.equals(attribute.getValue())) {
                    attribute.setValue(value);
                }
            }
        }
    }

    /** 주소는 OWASP가 빈칸 등을 %로 바꾼 뒤의 길이를 잰다. 앞에서 재면 두 번째 정화에서 달라진다. */
    private static void limitLinks(Document output, Removals removals) {
        for (Element link : output.body().select("a[href]")) {
            if (link.attr("href").length() > MAX_LINK) {
                link.removeAttr("href");
                link.removeAttr("rel");
                removals.add(Removal.Kind.ATTRIBUTE, "href", 1);
            }
        }
    }

    @Override
    public String withImageQuery(SanitizedBody body, UnaryOperator<String> query) {
        Document document = parse(body.html());
        boolean changed = false;
        for (Element image : document.body().select("img")) {
            Matcher source = STORED_SOURCE.matcher(image.attr("src"));
            if (source.matches()) {
                String value = query.apply(source.group(1));
                if (value != null) {
                    image.attr("src", image.attr("src") + "?" + value);
                    changed = true;
                }
            }
        }
        return changed ? document.body().html() : body.html();
    }

    private static Document parse(String html) {
        Document document = Jsoup.parseBodyFragment(html);
        document.outputSettings().prettyPrint(false);
        return document;
    }

    private static List<String> keys(Document document) {
        Set<String> keys = new LinkedHashSet<>();
        for (Element image : document.body().select("img")) {
            Matcher source = IMAGE_SOURCE.matcher(image.attr("src"));
            if (source.matches() && image.parents().stream().noneMatch(p -> DROPPED.contains(p.normalName()))) {
                keys.add(source.group(1));
            }
        }
        return List.copyOf(keys);
    }

    private static Map<String, Integer> declarations(Document document) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Element element : document.body().select("[style]")) {
            for (String declaration : element.attr("style").split(";")) {
                int colon = declaration.indexOf(':');
                if (colon > 0) {
                    String name = declaration.substring(0, colon).strip().toLowerCase(Locale.ROOT);
                    counts.merge(PROPERTY.matcher(name).matches() ? name : "other", 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    /** 블록 사이의 단어가 붙지 않게 하고 NFC로 바꾼다. */
    private static String text(Document document) {
        StringBuilder text = new StringBuilder();
        document.body().traverse(new NodeVisitor() {
            @Override
            public void head(Node node, int depth) {
                if (node instanceof TextNode words) {
                    text.append(words.getWholeText());
                } else if (node instanceof Element element && BLOCKS.contains(element.normalName())) {
                    text.append(' ');
                }
            }

            @Override
            public void tail(Node node, int depth) {
                if (node instanceof Element element && BLOCKS.contains(element.normalName())) {
                    text.append(' ');
                }
            }
        });
        return SPACES.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).replaceAll(" ").strip();
    }

    /** 앞 150 코드 포인트. 한 글자로 보이는 묶음(이모지 조합 등)의 중간에서는 자르지 않는다. */
    private static String summary(String text) {
        if (text.codePointCount(0, text.length()) <= SUMMARY_LENGTH) {
            return text;
        }
        int limit = text.offsetByCodePoints(0, SUMMARY_LENGTH);
        BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
        characters.setText(text);
        int end = characters.isBoundary(limit) ? limit : characters.preceding(limit);
        return text.substring(0, end).strip();
    }

    private static final class Removals implements HtmlChangeListener<Void> {

        private record Item(Removal.Kind kind, String name) {
        }

        private final Map<Item, Integer> counts = new LinkedHashMap<>();

        void add(Removal.Kind kind, String name, int count) {
            if (count <= 0) {
                return;
            }
            String shortened = name.length() <= MAX_NAME ? name
                    : name.substring(0, name.offsetByCodePoints(0, name.codePointCount(0, MAX_NAME)));
            Item item = new Item(kind, shortened);
            if (counts.containsKey(item) || counts.size() < MAX_REMOVAL_KINDS) {
                counts.merge(item, count, Integer::sum);
            }
        }

        @Override
        public void discardedTag(Void context, String element) {
            add(Removal.Kind.TAG, element, 1);
        }

        @Override
        public void discardedAttributes(Void context, String element, String... attributes) {
            for (String attribute : attributes) {
                add(Removal.Kind.ATTRIBUTE, attribute, 1);
            }
        }

        List<Removal> list() {
            return counts.entrySet().stream()
                    .map(e -> new Removal(e.getKey().kind(), e.getKey().name(), e.getValue()))
                    .toList();
        }
    }
}
