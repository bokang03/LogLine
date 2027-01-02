package com.logline.domain.blog.repository;

import com.logline.domain.blog.entity.Blog;
import com.logline.domain.blog.entity.BlogName;
import com.logline.domain.blog.entity.Handle;
import com.logline.domain.blog.entity.Intro;
import com.logline.domain.blog.enums.Theme;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcBlogRepository implements BlogRepository {

    private final JdbcClient db;

    JdbcBlogRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public void insert(long ownerId, Handle handle, BlogName name) {
        try {
            db.sql("INSERT INTO blogs (user_id, handle, name) VALUES (?, ?, ?)")
                    .params(ownerId, handle.value(), name.value())
                    .update();
        } catch (DuplicateKeyException e) {
            if (String.valueOf(e.getMessage()).contains("blogs_handle_key")) {
                throw new RuleViolation(Rule.HANDLE_TAKEN);
            }
            throw e;
        }
    }

    @Override
    public boolean retired(Handle handle) {
        return db.sql("SELECT EXISTS (SELECT 1 FROM retired_handles WHERE handle_hash = ?)")
                .param(sha256(handle.value()))
                .query(Boolean.class)
                .single();
    }

    @Override
    public Optional<Long> idOfOwner(long ownerId) {
        return db.sql("SELECT id FROM blogs WHERE user_id = ?").param(ownerId).query(Long.class).optional();
    }

    @Override
    public void lock(long blogId) {
        db.sql("SELECT id FROM blogs WHERE id = ? FOR UPDATE").param(blogId).query(Long.class).optional();
    }

    @Override
    public Optional<Blog> find(long blogId) {
        return db.sql("SELECT id, handle, name, intro, theme, profile_suspended_at, suspended_at, suspension_reason"
                        + " FROM blogs WHERE id = ?")
                .param(blogId)
                .query((row, index) -> new Blog(
                        row.getLong("id"),
                        new Handle(row.getString("handle")),
                        new BlogName(row.getString("name")),
                        new Intro(row.getString("intro")),
                        Theme.valueOf(row.getString("theme")),
                        instant(row.getTimestamp("profile_suspended_at")),
                        instant(row.getTimestamp("suspended_at")),
                        row.getString("suspension_reason")))
                .optional();
    }

    @Override
    public void save(Blog blog) {
        db.sql("UPDATE blogs SET name = ?, intro = ?, theme = ? WHERE id = ?")
                .params(blog.name().value(), blog.intro().value(), blog.theme().name(), blog.id())
                .update();
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
