package com.logline.domain.blog.entity;

import com.logline.domain.blog.enums.Theme;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.exception.rule.Texts;
import java.time.Instant;

/** 블로그 하나. 중단은 소개만 막는 것과 전체를 막는 것이 따로 있다(설계 5.8). */
public final class Blog {

    private final long id;
    private final Handle handle;
    private BlogName name;
    private Intro intro;
    private Theme theme;
    private Instant profileSuspendedAt;
    private Instant suspendedAt;
    private String suspensionReason;

    public Blog(long id, Handle handle, BlogName name, Intro intro, Theme theme,
            Instant profileSuspendedAt, Instant suspendedAt, String suspensionReason) {
        this.id = id;
        this.handle = handle;
        this.name = name;
        this.intro = intro;
        this.theme = theme;
        this.profileSuspendedAt = profileSuspendedAt;
        this.suspendedAt = suspendedAt;
        this.suspensionReason = suspensionReason;
    }

    /** 중단된 블로그의 주인도 고칠 수 있다. 중단은 그대로다. */
    public void change(BlogName name, Intro intro, Theme theme) {
        this.name = name;
        this.intro = intro;
        this.theme = theme;
    }

    public void suspendProfile(Instant now, String reason) {
        suspensionReason = requireReason(reason);
        if (profileSuspendedAt == null) {
            profileSuspendedAt = now;
        }
    }

    public void suspend(Instant now, String reason) {
        suspensionReason = requireReason(reason);
        if (suspendedAt == null) {
            suspendedAt = now;
        }
    }

    /** 해제하면 두 중단이 모두 풀린다. */
    public void release() {
        profileSuspendedAt = null;
        suspendedAt = null;
        suspensionReason = null;
    }

    private static String requireReason(String reason) {
        if (reason == null) {
            throw RuleViolation.invalid("reason", Reason.REQUIRED);
        }
        return Texts.lines("reason", reason, 10, 500);
    }

    public long id() {
        return id;
    }

    public Handle handle() {
        return handle;
    }

    public BlogName name() {
        return name;
    }

    public Intro intro() {
        return intro;
    }

    public Theme theme() {
        return theme;
    }

    public Instant profileSuspendedAt() {
        return profileSuspendedAt;
    }

    public Instant suspendedAt() {
        return suspendedAt;
    }

    public String suspensionReason() {
        return suspensionReason;
    }
}
