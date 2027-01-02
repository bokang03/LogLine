package com.logline.post.infrastructure;

import com.logline.post.domain.SanitizedBody;
import com.logline.post.domain.SanitizedPost;
import com.logline.post.domain.StaleBodies;
import java.util.Collection;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcStaleBodies implements StaleBodies {

    private final JdbcClient db;

    JdbcStaleBodies(JdbcClient db) {
        this.db = db;
    }

    @Override
    public List<StaleBody> published(int currentVersion, Collection<Long> skip, int limit) {
        return find("""
                SELECT p.id, p.blog_id, p.body_html FROM posts p
                WHERE p.sanitizer_version < :version AND p.body_html IS NOT NULL
                  AND p.id NOT IN (SELECT unnest(CAST(:skip AS bigint[])))
                ORDER BY p.id LIMIT :limit""", currentVersion, skip, limit);
    }

    @Override
    public List<StaleBody> drafts(int currentVersion, Collection<Long> skip, int limit) {
        return find("""
                SELECT p.id, p.blog_id, d.body_html FROM post_drafts d JOIN posts p ON p.id = d.post_id
                WHERE d.sanitizer_version < :version
                  AND p.id NOT IN (SELECT unnest(CAST(:skip AS bigint[])))
                ORDER BY p.id LIMIT :limit""", currentVersion, skip, limit);
    }

    private List<StaleBody> find(String sql, int version, Collection<Long> skip, int limit) {
        return db.sql(sql)
                .param("version", version)
                .param("skip", "{" + String.join(",", skip.stream().map(String::valueOf).toList()) + "}")
                .param("limit", limit)
                .query((row, i) -> new StaleBody(row.getLong(1), row.getLong(2), row.getString(3)))
                .list();
    }

    /** 글의 version, updated_at, edited_at과 이미지 연결은 바꾸지 않는다. */
    @Override
    public boolean replacePublished(StaleBody read, SanitizedPost result) {
        return db.sql("""
                UPDATE posts SET body_html = :html, sanitizer_version = :version, body_search = :search,
                    summary = :summary
                WHERE id = :id AND body_html = :read""")
                .param("html", result.body().html())
                .param("version", result.body().version())
                .param("search", result.searchText())
                .param("summary", result.summary())
                .param("id", read.postId())
                .param("read", read.html())
                .update() == 1;
    }

    @Override
    public boolean replaceDraft(StaleBody read, SanitizedBody body) {
        return db.sql("""
                UPDATE post_drafts SET body_html = :html, sanitizer_version = :version
                WHERE post_id = :id AND body_html = :read""")
                .param("html", body.html())
                .param("version", body.version())
                .param("id", read.postId())
                .param("read", read.html())
                .update() == 1;
    }
}
