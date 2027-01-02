package com.logline.post.infrastructure;

import com.logline.post.domain.Content;
import com.logline.post.domain.Post;
import com.logline.post.domain.PostRepository;
import com.logline.post.domain.ShareToken;
import com.logline.post.domain.Suspension;
import com.logline.post.domain.Tags;
import com.logline.post.domain.Visibility;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPostRepository implements PostRepository {

    static final String STATE = "SELECT p.id, p.blog_id, p.visibility, p.share_token, p.published_at, p.edited_at,"
            + " COALESCE(d.saved_at, p.edited_at, p.created_at) AS saved_at, d.post_id IS NOT NULL AS has_draft,"
            + " p.last_publish_key, p.version, p.trashed_at, p.suspended_at, p.suspension_reason, p.created_at,"
            + " p.updated_at";

    private final JdbcClient db;

    JdbcPostRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<Post> find(long blogId, long postId) {
        return db.sql(STATE + " FROM posts p LEFT JOIN post_drafts d ON d.post_id = p.id"
                        + " WHERE p.blog_id = ? AND p.id = ?")
                .params(blogId, postId)
                .query((row, i) -> new Post(state(row)))
                .optional();
    }

    @Override
    public Optional<Post> findByClientKey(long blogId, UUID clientKey) {
        return db.sql(STATE + " FROM posts p LEFT JOIN post_drafts d ON d.post_id = p.id"
                        + " WHERE p.blog_id = ? AND p.client_key = ?")
                .params(blogId, clientKey)
                .query((row, i) -> new Post(state(row)))
                .optional();
    }

    static Post.State state(ResultSet row) throws SQLException {
        String token = row.getString("share_token");
        Instant suspended = instant(row, "suspended_at");
        return new Post.State(row.getLong("id"), row.getLong("blog_id"),
                Visibility.valueOf(row.getString("visibility")), token == null ? null : new ShareToken(token),
                instant(row, "published_at"), instant(row, "edited_at"), instant(row, "saved_at"),
                row.getBoolean("has_draft"), row.getObject("last_publish_key", UUID.class), row.getLong("version"),
                instant(row, "trashed_at"),
                suspended == null ? null : new Suspension(suspended, row.getString("suspension_reason")),
                instant(row, "created_at"), instant(row, "updated_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        Timestamp value = row.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Timestamp time(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    @Override
    public long insert(Post post, UUID clientKey) {
        long id = db.sql("INSERT INTO posts (blog_id, client_key, version, created_at, updated_at)"
                        + " VALUES (?, ?, ?, ?, ?) RETURNING id")
                .params(post.blogId(), clientKey, post.version(), time(post.createdAt()), time(post.updatedAt()))
                .query(Long.class).single();
        saveDraft(id, post.newDraft(), post.savedAt());
        return id;
    }

    @Override
    public void save(Post post) {
        if (post.newPublication() != null) {
            publish(post, post.newPublication());
        }
        db.sql("UPDATE posts SET visibility = :visibility, share_token = :token, version = :version,"
                        + " last_publish_key = :publishKey, trashed_at = :trashed, suspended_at = :suspended,"
                        + " suspension_reason = :reason, updated_at = :updated WHERE id = :id")
                .param("visibility", post.visibility().name())
                .param("token", post.shareToken() == null ? null : post.shareToken().value())
                .param("version", post.version())
                .param("publishKey", post.lastPublishKey(), Types.OTHER)
                .param("trashed", time(post.trashedAt()), Types.TIMESTAMP)
                .param("suspended", time(post.suspension() == null ? null : post.suspension().since()),
                        Types.TIMESTAMP)
                .param("reason", post.suspension() == null ? null : post.suspension().reason(), Types.VARCHAR)
                .param("updated", time(post.updatedAt()))
                .param("id", post.id())
                .update();
        if (post.newDraft() != null) {
            saveDraft(post.id(), post.newDraft(), post.savedAt());
        } else if (post.draftDropped()) {
            db.sql("DELETE FROM post_drafts WHERE post_id = ?").param(post.id()).update();
        }
    }

    /** 상태와 공개 범위는 DB 제약 때문에 발행 내용과 한 문장으로 바꾼다. */
    private void publish(Post post, Content content) {
        db.sql("UPDATE posts SET state = 'PUBLISHED', visibility = :visibility, share_token = :token, mode = :mode,"
                        + " title = :title, body_html = :body, sanitizer_version = :sanitizer,"
                        + " body_search = :bodySearch, title_search = :titleSearch, tags_search = :tagsSearch,"
                        + " summary = :summary, event_date = :eventDate, published_at = :published,"
                        + " edited_at = :edited, cover_image_id = (SELECT id FROM images"
                        + " WHERE blog_id = :blogId AND image_key = :cover) WHERE id = :id")
                .param("visibility", post.visibility().name())
                .param("token", post.shareToken() == null ? null : post.shareToken().value(), Types.VARCHAR)
                .param("mode", content.mode().name())
                .param("title", content.title().value())
                .param("body", content.body().html())
                .param("sanitizer", content.body().version())
                .param("bodySearch", content.searchText())
                .param("titleSearch", content.title().searchText())
                .param("tagsSearch", content.tags().searchText())
                .param("summary", content.summary())
                .param("eventDate", content.eventDate() == null ? null : content.eventDate().value(), Types.DATE)
                .param("published", time(post.publishedAt()))
                .param("edited", time(post.editedAt()))
                .param("blogId", post.blogId())
                .param("cover", content.effectiveCoverKey(), Types.VARCHAR)
                .param("id", post.id())
                .update();
        db.sql("DELETE FROM post_tags WHERE post_id = ?").param(post.id()).update();
        List<Tags.Tag> tags = content.tags().list();
        for (int position = 0; position < tags.size(); position++) {
            db.sql("INSERT INTO post_tags (post_id, tag, tag_key, position) VALUES (?, ?, ?, ?)")
                    .params(post.id(), tags.get(position).name(), tags.get(position).key(), position)
                    .update();
        }
    }

    private void saveDraft(long postId, Content content, Instant savedAt) {
        db.sql("INSERT INTO post_drafts (post_id, mode, title, body_html, sanitizer_version, tags_json, event_date,"
                        + " cover_image_key, saved_at) VALUES (:id, :mode, :title, :body, :sanitizer,"
                        + " to_jsonb(CAST(:tags AS text[])), :eventDate, :cover, :saved)"
                        + " ON CONFLICT (post_id) DO UPDATE SET mode = EXCLUDED.mode, title = EXCLUDED.title,"
                        + " body_html = EXCLUDED.body_html, sanitizer_version = EXCLUDED.sanitizer_version,"
                        + " tags_json = EXCLUDED.tags_json, event_date = EXCLUDED.event_date,"
                        + " cover_image_key = EXCLUDED.cover_image_key, saved_at = EXCLUDED.saved_at")
                .param("id", postId)
                .param("mode", content.mode().name())
                .param("title", content.title().value())
                .param("body", content.body().html())
                .param("sanitizer", content.body().version())
                .param("tags", content.tags().names().toArray(String[]::new), Types.ARRAY)
                .param("eventDate", content.eventDate() == null ? null : content.eventDate().value(), Types.DATE)
                .param("cover", content.coverKey(), Types.VARCHAR)
                .param("saved", time(savedAt))
                .update();
    }

    @Override
    public void delete(long postId) {
        db.sql("DELETE FROM posts WHERE id = ?").param(postId).update();
    }

    @Override
    public List<Expired> trashedBefore(Instant before, int limit, long afterId) {
        return db.sql("SELECT id, blog_id FROM posts WHERE trashed_at < ? AND id > ? ORDER BY id LIMIT ?")
                .params(time(before), afterId, limit)
                .query((row, i) -> new Expired(row.getLong(1), row.getLong(2)))
                .list();
    }
}
