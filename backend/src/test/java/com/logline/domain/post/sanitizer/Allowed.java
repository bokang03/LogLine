package com.logline.domain.post.sanitizer;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Element;

/** 설계 4.1의 허용 목록만 남았는지 정화기와 따로 확인한다. */
public final class Allowed {

    private static final Set<String> TAGS = Set.of(("p br hr h1 h2 h3 h4 strong b em i u s del mark sub sup small "
            + "blockquote pre code ul ol li a img figure figcaption table caption thead tbody tfoot tr th td div "
            + "span details summary").split(" "));
    private static final Map<String, Set<String>> ATTRIBUTES = Map.of(
            "a", Set.of("href", "title", "rel"), "img", Set.of("src", "alt", "title", "width", "height"),
            "td", Set.of("colspan", "rowspan"), "th", Set.of("colspan", "rowspan"), "ol", Set.of("start"),
            "details", Set.of("open"));
    private static final List<String> PROPERTIES = List.of(("color background-color text-align font-size "
            + "font-weight font-style text-decoration line-height letter-spacing padding padding-top padding-right "
            + "padding-bottom padding-left border border-radius border-collapse width max-width vertical-align "
            + "list-style-type").split(" "));

    /** 붙여 넣거나 손으로 쓴 정상 글. 구조가 어색해도 저장이 거부되면 안 된다. */
    static final List<String> ORDINARY = List.of(
            "<p>`npm run` 명령과 {{ mustache }} 문법, ${template} 값</p>",
            "<pre><code>const a = `x ${y}`;\n{{#each}}\n  { { }\n{</code></pre>",
            "<p>끝이 여는 괄호 {</p><p>{</p>",
            "<pre>\n\n\n첫 줄 앞의 빈 줄</pre><pre>&#10;&#10;x</pre><textarea>\n\ny</textarea>",
            "<p>줄&#13;바꿈&#13;&#10;과&#0;&#9;탭</p><p title=\"a&#13;b&#10;c&#9;d\">x</p>",
            "<span><div>줄 안의 블록</div></span><a href=\"https://a.test\"><div>카드 링크</div></a>",
            "<p><ul><li>문단 안의 목록</li></ul></p><h1><p>제목 안의 문단</p></h1><h2><h3>겹친 제목</h3></h2>",
            "<ul><ul><li>바로 겹친 목록</li></ul></ul><li>목록 밖의 항목</li><ol><p>x</p></ol>",
            "<td>표 밖의 칸</td><tr><th>줄</th></tr><table><p>표 안의 문단</p><tr><td>1</td></tr></table>",
            "<table>\n  <tr>\n    <td>빈칸이 있는 표</td>\n  </tr>\n</table>",
            "<a href=\"https://a.test\">밖 <a href=\"https://b.test\">겹친 링크</a> 끝</a>",
            "<b><p>서식이 문단을 감쌈</p></b><i><b>어긋난</i> 닫기</b><p>닫지 않은 <em>강조<p>다음",
            "<div><figure><figcaption><p><br></p></figcaption></figure></div><p></p><span></span>",
            "<blockquote><pre><table><tr><td><details><summary><h4>깊은 조합</h4></summary></details></td></tr></table></pre></blockquote>",
            "<html><head><meta charset=\"utf-8\"></head><body><!--StartFragment--><p class=\"MsoNormal\" "
                    + "style=\"margin:0cm;mso-pagination:none\"><o:p></o:p><font face=\"맑은 고딕\">워드에서 붙여 넣기</font></p>"
                    + "<!--EndFragment--></body></html>",
            "<meta charset='utf-8'><b style=\"font-weight:normal;\" id=\"docs-internal-guid\"><p dir=\"ltr\" "
                    + "style=\"line-height:1.38;margin-top:0pt;\"><span style=\"font-size:11pt;font-family:Arial;"
                    + "white-space:pre-wrap;\">구글 문서에서 붙여 넣기</span></p></b>",
            "<p style=\"font-size:12px;;color:red ;\" class=\"  두 칸  \">&nbsp;공백&nbsp;</p>",
            "<p>a &lt; b &gt; c &amp; d \" e ' f = g + h @ i \\ j</p><p>&amp;lt;script&amp;gt; 👨‍👩‍👧‍👦 \u200b</p>");

    public static void assertOnlyAllowed(String html, Set<String> usable) {
        var body = Jsoup.parseBodyFragment(html).body();
        assertThat(body.nodeStream().filter(Comment.class::isInstance).toList()).as(html).isEmpty();
        for (Element element : body.select("*")) {
            if (element == body) {
                continue;
            }
            String tag = element.normalName();
            assertThat(TAGS).as(html).contains(tag);
            for (Attribute attribute : element.attributes()) {
                String name = attribute.getKey();
                String value = attribute.getValue();
                if (name.equals("class")) {
                    assertThat(value).as(html).matches("[A-Za-z0-9_\\- ]{0,200}");
                } else if (name.equals("style")) {
                    for (String declaration : value.split(";")) {
                        assertThat(PROPERTIES).as(html).contains(declaration.substring(0, declaration.indexOf(':')));
                        assertThat(declaration.substring(declaration.indexOf(':') + 1).toLowerCase()).as(html)
                                .doesNotContain("url(", "expression", "var(", "\\", "<");
                    }
                } else {
                    assertThat(ATTRIBUTES.getOrDefault(tag, Set.of())).as(html).contains(name);
                    if (name.equals("href")) {
                        assertThat(value).as(html).matches("(?i)(https?://|mailto:).*");
                    }
                    if (name.equals("src")) {
                        assertThat(usable).as(html).contains(value.replaceFirst("^/i/", ""));
                        assertThat(value).as(html).startsWith("/i/");
                    }
                }
            }
        }
    }

    private Allowed() {
    }
}
