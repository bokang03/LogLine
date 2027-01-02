package com.logline.domain.reader.controller;

import com.logline.domain.post.api.PublicPosts;
import com.logline.domain.reader.dto.response.Card;
import com.logline.domain.reader.repository.VisitorQueries;
import com.logline.domain.reader.service.Addresses;
import com.logline.domain.reader.service.ImageLinks;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.security.PreviewTokens;
import com.logline.global.site.OnSite;
import com.logline.global.site.SecurityHeaders;
import com.logline.global.site.Site;
import com.logline.global.site.SiteAddresses;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/** 블로그 화면(설계 3.2). 모두 읽기 전용이고 스크립트가 없다. */
@Controller
@OnSite(Site.BLOG)
class BlogPageController {

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("yyyy. M. d.", Locale.KOREA).withZone(ZoneId.of("Asia/Seoul"));
    private static final int MAX_CURSOR = 200;

    private final VisitorQueries visitors;
    private final PublicPosts posts;
    private final PreviewTokens tokens;
    private final ImageLinks links;
    private final SecurityHeaders headers;
    private final SiteAddresses addresses;

    BlogPageController(VisitorQueries visitors, PublicPosts posts, PreviewTokens tokens, ImageLinks links,
            SecurityHeaders headers, SiteAddresses addresses) {
        this.visitors = visitors;
        this.posts = posts;
        this.tokens = tokens;
        this.links = links;
        this.headers = headers;
        this.addresses = addresses;
    }

    @GetMapping("/@{handle}")
    String list(@PathVariable String handle, @RequestParam(required = false) String tag,
            @RequestParam(required = false) String cursor, Model model) {
        VisitorQueries.Blog blog = visitors.blog(Addresses.handle(handle)).orElseThrow(Addresses::notFound);
        String tagKey = tag == null ? null : posts.tagKey(tag)
                .orElseThrow(() -> RuleViolation.invalid("tag", Reason.FORMAT));
        VisitorQueries.Page page = visitors.posts(blog.id(), tagKey, after(cursor));
        model.addAttribute("blog", blog);
        model.addAttribute("tag", tag);
        model.addAttribute("styles", styles(blog));
        model.addAttribute("cards", page.posts().stream().map(post -> new Card(
                "/@" + blog.handle() + "/posts/" + post.id(), post.title(),
                date(post.eventDate(), post.publishedAt()), post.eventDate() == null, post.tags(), post.summary(),
                post.coverKey() == null ? null : "/i/" + post.coverKey() + "?size=thumb")).toList());
        model.addAttribute("next", page.nextCursor() == null ? null
                : Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(page.nextCursor().getBytes(StandardCharsets.US_ASCII)));
        return "blog/list";
    }

    @GetMapping("/@{handle}/posts/{id}")
    String post(@PathVariable String handle, @PathVariable String id, Model model) {
        OptionalLong number = Addresses.number(id);
        if (number.isEmpty()) {
            throw Addresses.notFound();
        }
        VisitorQueries.Post post = visitors.publicPost(Addresses.handle(handle), number.getAsLong())
                .orElseThrow(Addresses::notFound);
        String body = posts.publishedBody(post.blog().id(), post.id(), key -> null).orElse(null);
        // 본문을 읽는 사이에 공개 범위가 좁아졌으면 읽은 것을 내보내지 않는다.
        visitors.publicPost(handle, post.id()).orElseThrow(Addresses::notFound);
        show(model, post.blog(), post.title(), date(post.eventDate(), post.publishedAt()), post.eventDate() == null,
                post.tags(), body);
        model.addAttribute("summary", post.summary());
        model.addAttribute("ogImage",
                post.coverKey() == null ? null : addresses.blogOrigin() + "/i/" + post.coverKey());
        return "blog/frame";
    }

    @GetMapping("/p/{shareToken}")
    String shared(@PathVariable String shareToken, Model model) {
        VisitorQueries.Post post = visitors.sharedPost(Addresses.key(shareToken)).orElseThrow(Addresses::notFound);
        String body = posts.publishedBody(post.blog().id(), post.id(),
                key -> links.query(key, post.id(), shareToken)).orElse(null);
        visitors.sharedPost(shareToken).orElseThrow(Addresses::notFound);
        show(model, post.blog(), post.title(), date(post.eventDate(), post.publishedAt()), post.eventDate() == null,
                post.tags(), body);
        // 링크 공유 글의 오픈그래프에는 이미지를 넣지 않는다.
        model.addAttribute("summary", post.summary());
        return "blog/frame";
    }

    @GetMapping("/preview/{token}")
    String preview(@PathVariable String token, Model model, HttpServletResponse response) {
        PreviewTokens.Preview preview = tokens.verify(token).orElseThrow(Addresses::notFound);
        VisitorQueries.Preview head = visitors.preview(preview.postId(), preview.draft())
                .orElseThrow(Addresses::notFound);
        String query = "v=" + token;
        String body = (preview.draft()
                ? posts.draftBody(head.blog().id(), preview.postId(), key -> query)
                : posts.publishedBody(head.blog().id(), preview.postId(), key -> query)).orElse(null);
        headers.allowFramingByApp(response);
        boolean published = head.publishedAt() != null;
        show(model, head.blog(), head.title(),
                head.eventDate() == null && !published ? null : date(head.eventDate(), head.publishedAt()),
                head.eventDate() == null, head.tags(), body);
        return "blog/frame";
    }

    private void show(Model model, VisitorQueries.Blog blog, String title, String date, boolean publishedDate,
            List<String> tags, String body) {
        model.addAttribute("blog", blog);
        model.addAttribute("title", title);
        model.addAttribute("date", date);
        model.addAttribute("publishedDate", publishedDate);
        model.addAttribute("tags", tags);
        // 본문은 ShownBodies를 거친 것이다. 화면 틀의 한 곳에서만 HTML로 넣는다.
        model.addAttribute("body", body);
        model.addAttribute("styles", styles(blog));
    }

    private static List<String> styles(VisitorQueries.Blog blog) {
        return List.of("/assets/blog/theme-" + blog.theme().toLowerCase(Locale.ROOT) + ".css");
    }

    private static String date(String eventDate, Instant publishedAt) {
        return eventDate != null ? eventDate : publishedAt == null ? null : DATE.format(publishedAt);
    }

    /** 앞 화면이 준 값만 쓴다. */
    private static VisitorQueries.After after(String cursor) {
        if (cursor == null) {
            return null;
        }
        if (cursor.length() <= MAX_CURSOR) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII)
                        .split("\\.", -1);
                if (parts.length == 2 && parts[0].matches("[0-9]{1,17}")) {
                    long micros = Long.parseLong(parts[0]);
                    OptionalLong id = Addresses.number(parts[1]);
                    if (id.isPresent()) {
                        return new VisitorQueries.After(Instant.ofEpochSecond(micros / 1_000_000,
                                micros % 1_000_000 * 1_000), id.getAsLong());
                    }
                }
            } catch (IllegalArgumentException notBase64) {
                // 아래에서 형식 오류로 답한다.
            }
        }
        throw RuleViolation.invalid("cursor", Reason.FORMAT);
    }
}
