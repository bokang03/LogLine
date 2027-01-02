package com.logline.domain.blog.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class BlogQueries {

    /** scope는 BLOG(전체) 또는 PROFILE(소개만). */
    public record Suspension(String scope, String notice, Instant since) {
    }

    public record Settings(String handle, String name, String intro, String theme, Suspension suspension) {
    }

    private final JdbcClient db;

    BlogQueries(JdbcClient db) {
        this.db = db;
    }

    public Optional<Settings> ofOwner(long ownerId) {
        return db.sql("SELECT handle, name, intro, theme, profile_suspended_at, suspended_at, suspension_reason"
                        + " FROM blogs WHERE user_id = ?")
                .param(ownerId)
                .query((row, index) -> {
                    Timestamp whole = row.getTimestamp("suspended_at");
                    Timestamp profile = row.getTimestamp("profile_suspended_at");
                    Suspension suspension = whole == null && profile == null ? null : new Suspension(
                            whole != null ? "BLOG" : "PROFILE",
                            row.getString("suspension_reason"),
                            (whole != null ? whole : profile).toInstant());
                    return new Settings(row.getString("handle"), row.getString("name"), row.getString("intro"),
                            row.getString("theme"), suspension);
                })
                .optional();
    }
}
