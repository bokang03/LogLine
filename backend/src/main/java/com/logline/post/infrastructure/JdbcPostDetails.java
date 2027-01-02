package com.logline.post.infrastructure;

import com.logline.post.domain.PostDetails;
import com.logline.post.domain.PostMode;
import com.logline.post.domain.StoredBody;
import java.sql.Array;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPostDetails implements PostDetails {

    private final JdbcClient db;

    JdbcPostDetails(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<StoredBody> publishedBody(long blogId, long postId) {
        return db.sql("SELECT id, body_html, sanitizer_version FROM posts WHERE blog_id = ? AND id = ?"
                        + " AND body_html IS NOT NULL")
                .params(blogId, postId)
                .query((row, n) -> new StoredBody(row.getLong("id"), row.getString("body_html"),
                        row.getInt("sanitizer_version")))
                .optional();
    }

    @Override
    public Optional<Detail> find(long blogId, long postId) {
        return db.sql(JdbcPostRepository.STATE + ", COALESCE(d.mode, p.mode) AS edit_mode,"
                        + " CASE WHEN d.post_id IS NULL THEN p.title ELSE d.title END AS edit_title,"
                        + " CASE WHEN d.post_id IS NULL THEN p.body_html ELSE d.body_html END AS edit_body,"
                        + " CASE WHEN d.post_id IS NULL THEN p.sanitizer_version ELSE d.sanitizer_version END"
                        + " AS edit_version,"
                        + " (CASE WHEN d.post_id IS NULL THEN p.event_date ELSE d.event_date END)::text AS edit_date,"
                        + " CASE WHEN d.post_id IS NULL THEN i.image_key ELSE d.cover_image_key END AS edit_cover,"
                        + " CASE WHEN d.post_id IS NULL"
                        + " THEN ARRAY(SELECT tag FROM post_tags t WHERE t.post_id = p.id ORDER BY position)"
                        + " ELSE ARRAY(SELECT jsonb_array_elements_text(d.tags_json)) END AS edit_tags"
                        + " FROM posts p LEFT JOIN post_drafts d ON d.post_id = p.id"
                        + " LEFT JOIN images i ON i.id = p.cover_image_id"
                        + " WHERE p.blog_id = ? AND p.id = ?")
                .params(blogId, postId)
                .query((row, n) -> {
                    Array tags = row.getArray("edit_tags");
                    return new Detail(JdbcPostRepository.state(row), PostMode.valueOf(row.getString("edit_mode")),
                            row.getString("edit_title"),
                            new StoredBody(row.getLong("id"), row.getString("edit_body"), row.getInt("edit_version")),
                            List.of((String[]) tags.getArray()), row.getString("edit_date"),
                            row.getString("edit_cover"));
                })
                .optional();
    }
}
