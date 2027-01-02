package com.logline.post.presentation;

import com.logline.common.rule.InvalidField;
import com.logline.common.rule.InvalidField.Reason;
import com.logline.common.rule.Rule;
import com.logline.common.rule.RuleViolation;
import com.logline.common.security.RateLimiter;
import com.logline.common.security.SessionUser;
import com.logline.common.site.OnSite;
import com.logline.common.site.Site;
import com.logline.common.site.SiteAddresses;
import com.logline.post.application.ChangePost;
import com.logline.post.application.ContentInput;
import com.logline.post.application.PreviewPost;
import com.logline.post.application.ReadPost;
import com.logline.post.application.SavePost;
import com.logline.post.application.Saved;
import com.logline.post.application.Share;
import com.logline.post.query.PostQueries;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 설계 3.5의 글. 권한은 붙이지 않았으므로 회원만 부를 수 있다. 주인은 application이 확인한다. */
@RestController
@OnSite(Site.APP)
@RequestMapping("/api/posts")
class PostController {

    private static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;

    record Create(String clientKey, ContentInput content) {
    }

    record Draft(Long version, ContentInput content) {
    }

    record Publication(Long version, String publishKey, String visibility, ContentInput content) {
    }

    record Change(String visibility) {
    }

    record PreviewRequest(String source) {
    }

    record PreviewLink(String url, Instant expiresAt) {
        @Override
        public String toString() {
            return "PreviewLink";
        }
    }

    record ShareState(String visibility, String url) {
        @Override
        public String toString() {
            return "ShareState[" + visibility + "]";
        }
    }

    record SaveResult(long id, long version, Instant savedAt, String bodyHtml, List<Saved.Removed> removed) {
    }

    record PublishResult(long id, long version, Instant savedAt, String bodyHtml, List<Saved.Removed> removed,
            Instant publishedAt, ShareState share, boolean suspended) {
    }

    record Detail(long id, long version, String state, Instant savedAt, ReadPost.Editing editing, boolean hasDraft,
            Instant publishedAt, ShareState share, Instant trashedAt, ReadPost.Suspended suspension) {
    }

    private final SavePost saves;
    private final ChangePost changes;
    private final ReadPost reads;
    private final PostQueries queries;
    private final SiteAddresses addresses;
    private final JsonMapper json;
    private final RateLimiter creations;
    private final RateLimiter drafts;
    private final RateLimiter publications;
    private final RateLimiter stateChanges;
    private final PreviewPost previews;

    PostController(PreviewPost previews, SavePost saves, ChangePost changes, ReadPost reads, PostQueries queries, SiteAddresses addresses,
            JsonMapper json, Clock clock) {
        this.previews = previews;
        this.saves = saves;
        this.changes = changes;
        this.reads = reads;
        this.queries = queries;
        this.addresses = addresses;
        this.json = json;
        this.creations = new RateLimiter(60, Duration.ofHours(1), 10_000, clock);
        this.drafts = new RateLimiter(60, 10_000, clock);
        this.publications = new RateLimiter(60, 10_000, clock);
        this.stateChanges = new RateLimiter(120, 10_000, clock);
    }

    @GetMapping
    PostQueries.Page list(@RequestParam(defaultValue = "all") String filter,
            @RequestParam(required = false) String cursor) {
        return queries.mine(member(), filter, cursor);
    }

    /** 횟수를 확인한 뒤에 본문을 읽는다. */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SaveResult> create(HttpServletRequest request, HttpServletResponse response) {
        long memberId = member();
        limit(creations, memberId, response);
        Create body = read(request, Create.class);
        List<InvalidField> fields = new ArrayList<>();
        UUID clientKey = uuid("clientKey", body.clientKey(), fields);
        throwIf(fields);
        Saved saved = saves.create(memberId, clientKey, body.content());
        return ResponseEntity.status(saved.created() ? HttpStatus.CREATED : HttpStatus.OK).body(saveResult(saved));
    }

    @GetMapping("/{id}")
    Detail detail(@PathVariable long id) {
        ReadPost.View view = reads.read(member(), id);
        return new Detail(view.id(), view.version(), view.state(), view.savedAt(), view.editing(), view.hasDraft(),
                view.publishedAt(), share(view.share()), view.trashedAt(), view.suspension());
    }

    @PutMapping(path = "/{id}/draft", consumes = MediaType.APPLICATION_JSON_VALUE)
    SaveResult saveDraft(@PathVariable long id, HttpServletRequest request, HttpServletResponse response) {
        long memberId = member();
        limit(drafts, memberId, response);
        Draft body = read(request, Draft.class);
        List<InvalidField> fields = new ArrayList<>();
        long version = version(body.version(), fields);
        throwIf(fields);
        return saveResult(saves.saveDraft(memberId, id, version, body.content()));
    }

    @DeleteMapping("/{id}/draft")
    Detail discardDraft(@PathVariable long id, @RequestParam(required = false) Long version,
            HttpServletResponse response) {
        limitChange(response);
        List<InvalidField> fields = new ArrayList<>();
        long seen = version(version, fields);
        throwIf(fields);
        changes.discardDraft(member(), id, seen);
        return detail(id);
    }

    @PutMapping(path = "/{id}/publication", consumes = MediaType.APPLICATION_JSON_VALUE)
    PublishResult publish(@PathVariable long id, HttpServletRequest request, HttpServletResponse response) {
        long memberId = member();
        limit(publications, memberId, response);
        Publication body = read(request, Publication.class);
        List<InvalidField> fields = new ArrayList<>();
        long version = version(body.version(), fields);
        UUID publishKey = uuid("publishKey", body.publishKey(), fields);
        throwIf(fields);
        Saved saved = saves.publish(memberId, id, version, publishKey, body.visibility(), body.content());
        return new PublishResult(saved.id(), saved.version(), saved.savedAt(), saved.bodyHtml(), saved.removed(),
                saved.publishedAt(), share(saved.share()), saved.suspended());
    }

    @PutMapping("/{id}/visibility")
    ShareState changeVisibility(@PathVariable long id, @RequestBody Change change, HttpServletResponse response) {
        limitChange(response);
        return share(changes.changeVisibility(member(), id, change.visibility()));
    }

    @PostMapping("/{id}/share-link")
    @ResponseStatus(HttpStatus.CREATED)
    ShareState renewShareLink(@PathVariable long id, HttpServletResponse response) {
        limitChange(response);
        return share(changes.renewShareLink(member(), id));
    }

    @PutMapping("/{id}/trash")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void trash(@PathVariable long id, HttpServletResponse response) {
        limitChange(response);
        changes.trash(member(), id);
    }

    @DeleteMapping("/{id}/trash")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void restore(@PathVariable long id, HttpServletResponse response) {
        limitChange(response);
        changes.restore(member(), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable long id, HttpServletResponse response) {
        limitChange(response);
        changes.delete(member(), id);
    }

    @PostMapping(path = "/{id}/previews", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PreviewLink preview(@PathVariable long id, @RequestBody PreviewRequest request, HttpServletResponse response) {
        limitChange(response);
        PreviewPost.Issued issued = previews.issue(member(), id, request.source());
        return new PreviewLink(addresses.blogOrigin() + "/preview/" + issued.token(), issued.expiresAt());
    }

    /** 글 상태를 바꾸는 요청은 회원마다 합쳐서 센다(설계 3.5). */
    private void limitChange(HttpServletResponse response) {
        limit(stateChanges, member(), response);
    }

    private static long member() {
        return SessionUser.current().memberId();
    }

    private static void limit(RateLimiter limiter, long memberId, HttpServletResponse response) {
        long wait = limiter.tryAcquire("member:" + memberId);
        if (wait > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
            throw new RuleViolation(Rule.TOO_MANY_REQUESTS);
        }
    }

    /** 2MB까지만 읽는다(설계 3.1). 길이를 알리지 않고 보내는 요청도 같다. */
    private <T> T read(HttpServletRequest request, Class<T> type) {
        if (request.getContentLengthLong() > MAX_REQUEST_BYTES) {
            throw new RuleViolation(Rule.PAYLOAD_TOO_LARGE);
        }
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) {
                throw new RuleViolation(Rule.PAYLOAD_TOO_LARGE);
            }
            T value = json.readValue(body, type);
            if (value == null) {
                throw new RuleViolation(Rule.INVALID_INPUT);
            }
            return value;
        } catch (JacksonException | IOException e) {
            // 해석 오류의 글에는 본문이 섞일 수 있어 담지 않는다.
            throw new RuleViolation(Rule.INVALID_INPUT);
        }
    }

    private static long version(Long value, List<InvalidField> fields) {
        if (value == null) {
            fields.add(new InvalidField("version", Reason.REQUIRED));
            return 0;
        }
        if (value < 1) {
            fields.add(new InvalidField("version", Reason.RANGE));
        }
        return value;
    }

    private static UUID uuid(String name, String value, List<InvalidField> fields) {
        if (value == null) {
            fields.add(new InvalidField(name, Reason.REQUIRED));
            return null;
        }
        if (value.length() == 36) {
            try {
                return UUID.fromString(value);
            } catch (IllegalArgumentException e) {
                // 아래에서 형식 오류로 적는다.
            }
        }
        fields.add(new InvalidField(name, Reason.FORMAT));
        return null;
    }

    private static void throwIf(List<InvalidField> fields) {
        if (!fields.isEmpty()) {
            throw RuleViolation.invalid(fields);
        }
    }

    private static SaveResult saveResult(Saved saved) {
        return new SaveResult(saved.id(), saved.version(), saved.savedAt(), saved.bodyHtml(), saved.removed());
    }

    /** 비공개이거나 발행 전이면 주소가 없다. */
    private ShareState share(Share share) {
        String url = null;
        if (share.published() && share.visibility().equals("PUBLIC")) {
            url = addresses.blogOrigin() + "/@" + SessionUser.current().handle() + "/posts/" + share.postId();
        } else if (share.published() && share.visibility().equals("UNLISTED")) {
            url = addresses.blogOrigin() + "/p/" + share.token();
        }
        return new ShareState(share.visibility(), url);
    }
}
