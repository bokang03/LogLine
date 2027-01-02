package com.logline.domain.post.service;

import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.repository.PostDetails;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** 주인이 보는 글 하나(설계 3.5). 저장한 본문은 ShownBodies를 거쳐서만 내보낸다. */
@Service
public class ReadPost {

    private static final Pattern FIRST_IMAGE = Pattern.compile("<img\\s[^>]*?src=\"/i/([A-Za-z0-9_-]{22})\"");

    public record Editing(String mode, String title, String bodyHtml, List<String> tags, String eventDate,
            String coverImageKey) {
    }

    public record Suspended(String notice, Instant since) {
    }

    public record View(long id, long version, String state, Instant savedAt, Editing editing, boolean hasDraft,
            Instant publishedAt, Share share, Instant trashedAt, Suspended suspension) {
    }

    private final PostDetails details;
    private final ShownBodies bodies;
    private final BlogOwners owners;

    ReadPost(PostDetails details, ShownBodies bodies, BlogOwners owners) {
        this.details = details;
        this.bodies = bodies;
        this.owners = owners;
    }

    public View read(long memberId, long postId) {
        long blogId = owners.idOfOwner(memberId).orElseThrow(() -> new RuleViolation(Rule.LOGIN_REQUIRED));
        PostDetails.Detail detail = details.find(blogId, postId)
                .orElseThrow(() -> new RuleViolation(Rule.NOT_FOUND));
        Post post = new Post(detail.post());
        // null은 빈 글이 아니라 지금 안전하게 보여 줄 수 없다는 뜻이다.
        String body = bodies.of(detail.body()).map(SanitizedBody::html).orElse(null);
        return new View(post.id(), post.version(), post.isPublished() ? "PUBLISHED" : "DRAFT", post.savedAt(),
                new Editing(detail.mode().name(), detail.title(), body, detail.tags(), detail.eventDate(),
                        chosenCover(post.hasDraft(), detail.coverKey(), body)),
                post.hasDraft(), post.publishedAt(), Share.of(post), post.trashedAt(),
                post.suspension() == null ? null
                        : new Suspended(post.suspension().reason(), post.suspension().since()));
    }

    /** 발행본에는 실제로 쓴 대표 이미지가 있다. 본문의 첫 이미지와 같으면 고르지 않은 것으로 돌려준다. */
    private static String chosenCover(boolean fromDraft, String coverKey, String body) {
        if (fromDraft || coverKey == null || body == null) {
            return coverKey;
        }
        Matcher first = FIRST_IMAGE.matcher(body);
        return first.find() && first.group(1).equals(coverKey) ? null : coverKey;
    }
}
