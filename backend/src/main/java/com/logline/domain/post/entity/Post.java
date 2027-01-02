package com.logline.domain.post.entity;

import com.logline.domain.post.enums.Visibility;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 글 한 편(설계 1.7, 4.3). 임시저장과 발행본을 함께 가진다. 저장해 둔 본문은 읽지 않고, 있는지만 안다.
 * 이번에 바꾼 내용은 newDraft, newPublication, draftDropped로 저장소에 알린다.
 */
public final class Post {

    /** 저장된 상태. 저장소가 읽어 만든다. */
    public record State(long id, long blogId, Visibility visibility, ShareToken shareToken, Instant publishedAt,
            Instant editedAt, Instant savedAt, boolean hasDraft, UUID lastPublishKey, long version, Instant trashedAt,
            Suspension suspension, Instant createdAt, Instant updatedAt) {
    }

    private final long id;
    private final long blogId;
    private final Instant createdAt;
    private Visibility visibility;
    private ShareToken shareToken;
    private Instant publishedAt;
    private Instant editedAt;
    private Instant savedAt;
    private boolean hasDraft;
    private UUID lastPublishKey;
    private long version;
    private Instant trashedAt;
    private Suspension suspension;
    private Instant updatedAt;

    private Content newDraft;
    private Content newPublication;
    private boolean draftDropped;

    public Post(State state) {
        id = state.id();
        blogId = state.blogId();
        createdAt = state.createdAt();
        visibility = state.visibility();
        shareToken = state.shareToken();
        publishedAt = state.publishedAt();
        editedAt = state.editedAt();
        savedAt = state.savedAt();
        hasDraft = state.hasDraft();
        lastPublishKey = state.lastPublishKey();
        version = state.version();
        trashedAt = state.trashedAt();
        suspension = state.suspension();
        updatedAt = state.updatedAt();
    }

    /** 새 글은 버전 1의 임시저장이다. 번호는 저장소가 준다. */
    public static Post create(long blogId, Content content, Instant now) {
        Post post = new Post(new State(0, blogId, Visibility.PRIVATE, null, null, null, now, true, null, 1, null,
                null, now, now));
        post.newDraft = content;
        return post;
    }

    /** 임시저장. 발행본은 바꾸지 않는다. */
    public void saveDraft(long seenVersion, Content content, Instant now) {
        requireNotTrashed();
        requireLatest(seenVersion);
        newDraft = content;
        hasDraft = true;
        changed(now);
    }

    /** 임시저장을 버리고 발행본으로 돌아간다. */
    public void discardDraft(long seenVersion, Instant now) {
        requireNotTrashed();
        requirePublished();
        requireLatest(seenVersion);
        draftDropped = true;
        hasDraft = false;
        savedAt = editedAt;
        version++;
        updatedAt = now;
    }

    /** 발행. 같은 키로 다시 오면 아무것도 바꾸지 않고 false를 돌려준다. */
    public boolean publish(long seenVersion, UUID publishKey, Content content, Visibility target, Instant now,
            Supplier<ShareToken> newToken) {
        if (isResend(publishKey)) {
            return false;
        }
        requireNotTrashed();
        requireLatest(seenVersion);
        content.requireTitle();
        applyVisibility(target, newToken);
        newPublication = content;
        draftDropped = true;
        hasDraft = false;
        if (publishedAt == null) {
            publishedAt = now; // 발행일은 처음 한 번만 정한다
        }
        editedAt = now;
        lastPublishKey = publishKey;
        changed(now);
        return true;
    }

    public boolean isResend(UUID publishKey) {
        return publishKey.equals(lastPublishKey);
    }

    public void changeVisibility(Visibility target, Supplier<ShareToken> newToken) {
        requireNotTrashed();
        requirePublished();
        applyVisibility(target, newToken);
    }

    /** 링크 공유를 유지한 채 토큰만 바꾼다. 예전 링크는 끊긴다. */
    public void renewShareLink(Supplier<ShareToken> newToken) {
        requireNotTrashed();
        if (suspension != null) {
            throw new RuleViolation(Rule.SHARING_BLOCKED);
        }
        if (visibility != Visibility.UNLISTED) {
            throw new RuleViolation(Rule.NOT_UNLISTED);
        }
        shareToken = newToken.get();
    }

    /** 이미 휴지통이면 처음 넣은 시각을 지킨다. */
    public void trash(Instant now) {
        if (trashedAt == null) {
            trashedAt = now;
        }
    }

    /** 이전 공개 범위와 중단 상태로 돌아간다. */
    public void restore() {
        trashedAt = null;
    }

    public void requirePurgeable() {
        if (trashedAt == null) {
            throw new RuleViolation(Rule.NOT_IN_TRASH);
        }
    }

    /** 운영자의 중단(10번 작업). 공개 범위는 그대로 둔다. */
    public void suspend(Instant now, String reason) {
        if (suspension == null) {
            suspension = new Suspension(now, reason);
        }
    }

    public void liftSuspension() {
        suspension = null;
    }

    /** 잠그기 전의 확인에도 쓴다. 저장, 발행을 받을 수 있는 상태인지 본다. */
    public void requireWritable(long seenVersion) {
        requireNotTrashed();
        requireLatest(seenVersion);
    }

    /** 중단된 글은 지금보다 넓게 공개할 수 없다. 링크 공유가 되면 새 토큰을 만들고, 벗어나면 지운다. */
    private void applyVisibility(Visibility target, Supplier<ShareToken> newToken) {
        if (target == visibility) {
            return;
        }
        if (suspension != null && target != Visibility.PRIVATE) {
            throw new RuleViolation(Rule.SHARING_BLOCKED);
        }
        visibility = target;
        shareToken = target == Visibility.UNLISTED ? newToken.get() : null;
    }

    private void changed(Instant now) {
        savedAt = now;
        updatedAt = now;
        version++;
    }

    private void requireNotTrashed() {
        if (trashedAt != null) {
            throw new RuleViolation(Rule.POST_TRASHED);
        }
    }

    private void requirePublished() {
        if (publishedAt == null) {
            throw new RuleViolation(Rule.NOT_PUBLISHED);
        }
    }

    private void requireLatest(long seenVersion) {
        if (seenVersion != version) {
            throw new RuleViolation(Rule.EDIT_CONFLICT,
                    Map.of("latestVersion", version, "savedAt", savedAt.toString()));
        }
    }

    public long id() {
        return id;
    }

    public long blogId() {
        return blogId;
    }

    public Visibility visibility() {
        return visibility;
    }

    public ShareToken shareToken() {
        return shareToken;
    }

    public boolean isPublished() {
        return publishedAt != null;
    }

    public Instant publishedAt() {
        return publishedAt;
    }

    public Instant editedAt() {
        return editedAt;
    }

    public Instant savedAt() {
        return savedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public boolean hasDraft() {
        return hasDraft;
    }

    public UUID lastPublishKey() {
        return lastPublishKey;
    }

    public long version() {
        return version;
    }

    public Instant trashedAt() {
        return trashedAt;
    }

    public Suspension suspension() {
        return suspension;
    }

    public Content newDraft() {
        return newDraft;
    }

    public Content newPublication() {
        return newPublication;
    }

    public boolean draftDropped() {
        return draftDropped;
    }
}
