package com.logline.domain.post.service;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.image.api.ImageUsage;
import com.logline.domain.post.entity.Content;
import com.logline.domain.post.entity.EventDate;
import com.logline.domain.post.entity.PlainText;
import com.logline.domain.post.entity.Post;
import com.logline.domain.post.entity.Removal;
import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.SanitizedPost;
import com.logline.domain.post.entity.ShareToken;
import com.logline.domain.post.entity.StoredBody;
import com.logline.domain.post.entity.Tags;
import com.logline.domain.post.entity.Title;
import com.logline.domain.post.enums.PostMode;
import com.logline.domain.post.enums.Visibility;
import com.logline.domain.post.repository.PostDetails;
import com.logline.domain.post.repository.PostRepository;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.domain.post.scheduler.SanitizeFailures;
import com.logline.global.exception.rule.FieldCheck;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.util.LockRetry;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/**
 * 만들기, 임시저장, 발행(설계 1.8, 5.3). 순서는 짧은 확인, 이미지 키, 쓸 수 있는 키 확인, 트랜잭션 밖의
 * 정화, 블로그 잠금, 다시 읽어 확인하고 저장이다. 앞의 확인은 쓸데없는 정화를 줄일 뿐이고 판단은 잠근
 * 뒤에 한다.
 *
 * <p>다시 보낸 요청은 보낸 내용이 아니라 저장되어 있는 내용으로 답한다. 첫 응답을 놓친 편집기가 그 사이
 * 더 쓴 내용을 보내도 저장된 것으로 믿지 않게 한다.
 */
@Service
public class SavePost {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final PostRepository posts;
    private final PostDetails details;
    private final ShownBodies bodies;
    private final BodySanitizer sanitizer;
    private final ImageUsage images;
    private final BlogOwners owners;
    private final BlogLocks locks;
    private final LockRetry transactions;
    private final SanitizeFailures failures;
    private final Clock clock;

    SavePost(PostRepository posts, PostDetails details, ShownBodies bodies, BodySanitizer sanitizer, ImageUsage images, BlogOwners owners, BlogLocks locks,
            LockRetry transactions, SanitizeFailures failures, Clock clock) {
        this.posts = posts;
        this.details = details;
        this.bodies = bodies;
        this.sanitizer = sanitizer;
        this.images = images;
        this.owners = owners;
        this.locks = locks;
        this.transactions = transactions;
        this.failures = failures;
        this.clock = clock;
    }

    public Saved create(long memberId, UUID clientKey, ContentInput input) {
        Draft draft = check(input, false);
        long blogId = blogOf(memberId);
        Supplier<Optional<Resent>> resent = () -> posts.findByClientKey(blogId, clientKey)
                .map(post -> new Resent(post, 1, post.createdAt(),
                        details.find(blogId, post.id()).orElseThrow().body()));
        return save(memberId, blogId, null, draft, null, resent, (content, removed) -> {
            Optional<Resent> done = resent.get();
            if (done.isPresent()) {
                return new Outcome(null, done.get());
            }
            Post post = Post.create(blogId, content, now());
            requireImages(blogId, content);
            long id = posts.insert(post, clientKey);
            images.replace(blogId, id, List.of(), content.usedImageKeys());
            return written(id, post.version(), post.savedAt(), content, removed, true, post);
        });
    }

    public Saved saveDraft(long memberId, long postId, long version, ContentInput input) {
        Draft draft = check(input, false);
        long blogId = blogOf(memberId);
        Supplier<Void> precheck = () -> {
            find(blogId, postId).requireWritable(version);
            return null;
        };
        return save(memberId, blogId, postId, draft, precheck, null, (content, removed) -> {
            Post post = find(blogId, postId);
            post.saveDraft(version, content, now());
            requireImages(blogId, content);
            posts.save(post);
            images.replaceDraft(blogId, postId, content.usedImageKeys());
            return written(postId, post.version(), post.savedAt(), content, removed, false, post);
        });
    }

    public Saved publish(long memberId, long postId, long version, UUID publishKey, String visibility,
            ContentInput input) {
        FieldCheck fields = new FieldCheck();
        Visibility target = fields.check(() -> visibility(visibility));
        Draft draft = fields.check(() -> check(input, true));
        fields.throwIfInvalid();
        long blogId = blogOf(memberId);
        Supplier<Void> precheck = () -> {
            Post post = find(blogId, postId);
            if (!post.isResend(publishKey)) {
                post.requireWritable(version);
            }
            return null;
        };
        // 처음 성공했을 때의 버전. 지금 값을 주면 그 사이 다른 창이 저장한 것을 덮어쓰게 된다.
        Supplier<Optional<Resent>> resent = () -> Optional.of(find(blogId, postId))
                .filter(post -> post.isResend(publishKey))
                .map(post -> published(blogId, post, version + 1));
        return save(memberId, blogId, postId, draft, precheck, resent, (content, removed) -> {
            Post post = find(blogId, postId);
            if (!post.publish(version, publishKey, content, target, now(), SavePost::newToken)) {
                return new Outcome(null, published(blogId, post, version + 1));
            }
            requireImages(blogId, content);
            posts.save(post);
            images.replace(blogId, postId, content.usedImageKeys(), List.of());
            return written(postId, post.version(), post.savedAt(), content, removed, false, post);
        });
    }

    static Visibility visibility(String value) {
        if (value == null) {
            throw RuleViolation.invalid("visibility", Reason.REQUIRED);
        }
        try {
            return Visibility.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw RuleViolation.invalid("visibility", Reason.FORMAT);
        }
    }

    static ShareToken newToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return new ShareToken(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    /** 정화하기 전에 확인한 값 */
    private record Draft(PostMode mode, Title title, String bodyHtml, Tags tags, EventDate eventDate,
            String coverKey) {
    }

    private Draft check(ContentInput input, boolean publishing) {
        if (input == null) {
            throw RuleViolation.invalid("content", Reason.REQUIRED);
        }
        FieldCheck fields = new FieldCheck();
        PostMode mode = fields.check(() -> mode(input.mode()));
        Title title = fields.check(() -> {
            Title value = Title.of(input.title());
            if (publishing && value.isEmpty()) {
                throw RuleViolation.invalid("title", Reason.REQUIRED);
            }
            return value;
        });
        Tags tags = fields.check(() -> Tags.of(input.tags()));
        EventDate eventDate = fields.check(() -> EventDate.of(input.eventDate(), now()));
        fields.throwIfInvalid();
        String body = input.bodyHtml() == null ? "" : PlainText.storable(input.bodyHtml());
        String cover = input.coverImageKey() == null || input.coverImageKey().isEmpty() ? null : input.coverImageKey();
        return new Draft(mode, title, body, tags, eventDate, cover);
    }

    private static PostMode mode(String value) {
        if (value == null) {
            throw RuleViolation.invalid("mode", Reason.REQUIRED);
        }
        try {
            return PostMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw RuleViolation.invalid("mode", Reason.FORMAT);
        }
    }

    private long blogOf(long memberId) {
        return owners.idOfOwner(memberId).orElseThrow(() -> new RuleViolation(Rule.LOGIN_REQUIRED));
    }

    private Post find(long blogId, long postId) {
        return posts.find(blogId, postId).orElseThrow(() -> new RuleViolation(Rule.NOT_FOUND));
    }

    private interface Write {
        Outcome apply(Content content, List<Saved.Removed> removed);
    }

    /** 이미 처리한 요청. 본문은 트랜잭션 밖에서 ShownBodies를 거쳐 낸다. */
    private record Resent(Post post, long version, Instant savedAt, StoredBody body) {
    }

    /** 이번에 저장했으면 saved, 이미 처리한 요청이면 resent다. */
    private record Outcome(Saved saved, Resent resent) {
    }

    private Resent published(long blogId, Post post, long version) {
        return new Resent(post, version, post.editedAt(),
                details.publishedBody(blogId, post.id()).orElseThrow());
    }

    /** 잠근 뒤에 이미지가 없어졌다. 되돌리고 처음부터 다시 한다. */
    private static final class ImagesGone extends RuntimeException {
        private ImagesGone() {
            super(null, null, false, false);
        }
    }

    private Saved save(long memberId, long blogId, Long postId, Draft draft, Supplier<Void> precheck,
            Supplier<Optional<Resent>> resent, Write write) {
        // 이미 처리한 요청이면 정화하지 않는다. 판단은 잠근 뒤에 한 번 더 한다.
        if (resent != null && transactions.inTransaction(resent).isPresent()) {
            Optional<Resent> done = transactions.inTransaction(() -> {
                locks.lock(blogId);
                blogOf(memberId);
                return resent.get();
            });
            if (done.isPresent()) {
                return answer(done.get());
            }
        }
        for (int attempt = 0; attempt < 2; attempt++) {
            if (precheck != null) {
                transactions.inTransaction(precheck);
            }
            Prepared prepared = prepare(memberId, blogId, postId, draft);
            try {
                Outcome outcome = transactions.inTransaction(() -> {
                    locks.lock(blogId);
                    // 잠그는 사이에 탈퇴했으면 블로그가 없다(설계 6.4).
                    blogOf(memberId);
                    return write.apply(prepared.content(), prepared.removed());
                });
                return outcome.saved() != null ? outcome.saved() : answer(outcome.resent());
            } catch (ImagesGone e) {
                // 한 번만 다시 한다. 없어진 이미지는 다음 정화에서 빠지고 제거 목록에 나온다.
            }
        }
        throw new RuleViolation(Rule.BUSY);
    }

    private record Prepared(Content content, List<Saved.Removed> removed) {
    }

    /** 트랜잭션 밖에서 정화한다. */
    private Prepared prepare(long memberId, long blogId, Long postId, Draft draft) {
        try {
            List<String> inBody = sanitizer.imageKeys(memberId, draft.bodyHtml());
            Set<String> wanted = new HashSet<>(inBody);
            if (draft.coverKey() != null) {
                wanted.add(draft.coverKey());
            }
            Set<String> usable = transactions.inTransaction(() -> images.usable(blogId, wanted));
            SanitizedPost clean = sanitizer.sanitize(memberId, draft.bodyHtml(), usable);
            String cover = draft.coverKey() != null && usable.contains(draft.coverKey()) ? draft.coverKey() : null;
            List<Removal> removed = new ArrayList<>(clean.removed());
            // 본문에 있는 이미지는 정화기가 이미 적었다.
            if (draft.coverKey() != null && cover == null && !inBody.contains(draft.coverKey())) {
                addUnavailable(removed);
            }
            Content content = new Content(draft.mode(), draft.title(), clean.body(), clean.searchText(),
                    clean.summary(), draft.tags(), draft.eventDate(), cover, clean.imageKeys());
            return new Prepared(content, removed.stream()
                    .map(r -> new Saved.Removed(r.kind().name(), r.name(), r.count()))
                    .toList());
        } catch (RuleViolation e) {
            if (e.rule() == Rule.SANITIZE_FAILED && !e.limit()) {
                failures.rejected(postId, draft.bodyHtml().length());
            }
            throw e;
        }
    }

    private static void addUnavailable(List<Removal> removed) {
        for (int i = 0; i < removed.size(); i++) {
            Removal r = removed.get(i);
            if (r.kind() == Removal.Kind.IMAGE && r.name().equals("UNAVAILABLE")) {
                removed.set(i, new Removal(r.kind(), r.name(), r.count() + 1));
                return;
            }
        }
        if (removed.size() >= 50) {
            removed.removeLast();
        }
        removed.add(new Removal(Removal.Kind.IMAGE, "UNAVAILABLE", 1));
    }

    private void requireImages(long blogId, Content content) {
        if (!images.usable(blogId, content.usedImageKeys()).containsAll(content.usedImageKeys())) {
            throw new ImagesGone();
        }
    }

    private static Outcome written(long id, long version, Instant savedAt, Content content,
            List<Saved.Removed> removed, boolean created, Post post) {
        return new Outcome(new Saved(id, version, savedAt, content.body().html(), removed, created,
                post.publishedAt(), Share.of(id, post), post.suspension() != null), null);
    }

    /** null은 빈 글이 아니라 지금 안전하게 보여 줄 수 없다는 뜻이다. */
    private Saved answer(Resent resent) {
        Post post = resent.post();
        String body = bodies.of(resent.body()).map(SanitizedBody::html).orElse(null);
        return new Saved(post.id(), resent.version(), resent.savedAt(), body, List.of(), false, post.publishedAt(),
                Share.of(post.id(), post), post.suspension() != null);
    }

    /** DB가 담는 정밀도. 처음 답과 다시 보낸 요청의 답이 같아야 한다. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
