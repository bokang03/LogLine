package com.logline.domain.post.repository;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** 내 글 목록(설계 3.5). 고친 시각 최신순으로 30개씩. */
@Repository
@Transactional(readOnly = true)
public class PostQueries {

    private static final int PAGE = 30;
    private static final int MAX_CURSOR = 200;
    private static final Pattern CURSOR = Pattern.compile("([0-9]{1,18})\\.([0-9]{1,18})");

    public record Item(long id, String title, String state, String visibility, boolean hasDraft, boolean suspended,
            Instant trashedAt, Instant purgeAt, Instant publishedAt, Instant updatedAt) {
        @Override
        public String toString() {
            return "Item[id=" + id + "]";
        }
    }

    public record Page(List<Item> items, String nextCursor) {
    }

    private final JdbcClient db;

    PostQueries(JdbcClient db) {
        this.db = db;
    }

    /** filter는 all, draft, published, trash. */
    public Page mine(long ownerId, String filter, String cursor) {
        String condition = switch (filter) {
            case "all" -> "p.trashed_at IS NULL";
            case "draft" -> "p.trashed_at IS NULL AND p.state = 'DRAFT'";
            case "published" -> "p.trashed_at IS NULL AND p.state = 'PUBLISHED'";
            case "trash" -> "p.trashed_at IS NOT NULL";
            default -> throw RuleViolation.invalid("filter", Reason.FORMAT);
        };
        Position after = cursor == null ? null : Position.read(cursor);
        var query = db.sql("SELECT p.id, COALESCE(p.title, d.title, '') AS title, p.state, p.visibility,"
                        + " d.post_id IS NOT NULL AS has_draft, p.suspended_at IS NOT NULL AS suspended,"
                        + " p.trashed_at, p.trashed_at + interval '30 days' AS purge_at, p.published_at, p.updated_at"
                        + " FROM posts p JOIN blogs b ON b.id = p.blog_id"
                        + " LEFT JOIN post_drafts d ON d.post_id = p.id"
                        + " WHERE b.user_id = :owner AND " + condition
                        + (after == null ? "" : " AND (p.updated_at, p.id) < (:updated, :id)")
                        + " ORDER BY p.updated_at DESC, p.id DESC LIMIT :limit")
                .param("owner", ownerId)
                .param("limit", PAGE + 1);
        if (after != null) {
            query = query.param("updated", Timestamp.from(after.updatedAt())).param("id", after.id());
        }
        List<Item> items = new ArrayList<>(query.query((row, i) -> item(row)).list());
        String next = null;
        if (items.size() > PAGE) {
            items.removeLast();
            next = Position.of(items.getLast()).write();
        }
        return new Page(items, next);
    }

    private static Item item(ResultSet row) throws SQLException {
        return new Item(row.getLong("id"), row.getString("title"), row.getString("state"),
                row.getString("visibility"), row.getBoolean("has_draft"), row.getBoolean("suspended"),
                instant(row, "trashed_at"), instant(row, "purge_at"), instant(row, "published_at"),
                instant(row, "updated_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    /** 마지막으로 준 글의 자리. DB의 시각은 마이크로초까지다. */
    private record Position(Instant updatedAt, long id) {

        static Position of(Item item) {
            return new Position(item.updatedAt(), item.id());
        }

        String write() {
            long micros = ChronoUnit.MICROS.between(Instant.EPOCH, updatedAt);
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((micros + "." + id).getBytes(StandardCharsets.US_ASCII));
        }

        static Position read(String cursor) {
            if (cursor.length() <= MAX_CURSOR) {
                try {
                    Matcher parts = CURSOR.matcher(
                            new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.US_ASCII));
                    if (parts.matches()) {
                        return new Position(Instant.EPOCH.plus(Long.parseLong(parts.group(1)), ChronoUnit.MICROS),
                                Long.parseLong(parts.group(2)));
                    }
                } catch (IllegalArgumentException notBase64) {
                    // 아래에서 거절한다.
                }
            }
            throw RuleViolation.invalid("cursor", Reason.FORMAT);
        }
    }
}
