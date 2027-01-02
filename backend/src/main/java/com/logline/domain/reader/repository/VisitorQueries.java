package com.logline.domain.reader.repository;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 방문자가 보는 모든 읽기. <b>볼 수 있는 조건(설계 4.3)은 이 클래스에만 적는다.</b> 글, 목록, 링크 공유,
 * 이미지, 오픈그래프가 모두 아래 상수를 거친다.
 */
@Repository
public class VisitorQueries {

    private static final int PAGE = 20;

    /** 블로그(b)가 열려 있다. */
    private static final String OPEN_BLOG = "b.suspended_at IS NULL";

    /** 글(p)을 거두지 않았다: 휴지통과 게시 중단이 아니고 블로그가 열려 있다. */
    private static final String NOT_WITHDRAWN = "p.trashed_at IS NULL AND p.suspended_at IS NULL AND " + OPEN_BLOG;

    private static final String PUBLISHED = "p.state = 'PUBLISHED' AND " + NOT_WITHDRAWN;

    /** 누구나 보는 글 */
    private static final String PUBLIC = PUBLISHED + " AND p.visibility = 'PUBLIC'";

    /** 토큰이 맞아야 보는 글. 토큰 비교는 부르는 쿼리가 한다. */
    private static final String UNLISTED = PUBLISHED + " AND p.visibility = 'UNLISTED'";

    private static final String BLOG_COLUMNS = "b.id AS blog_id, b.handle, b.theme,"
            + " CASE WHEN b.profile_suspended_at IS NULL THEN b.name ELSE '@' || b.handle END AS blog_name,"
            + " CASE WHEN b.profile_suspended_at IS NULL THEN b.intro ELSE '' END AS blog_intro";

    private static final String POSTS = "SELECT " + BLOG_COLUMNS + ", p.id, p.title, p.summary, p.published_at,"
            + " p.event_date::text AS event_date, i.image_key AS cover_key,"
            + " ARRAY(SELECT tag FROM post_tags t WHERE t.post_id = p.id ORDER BY position) AS tags"
            + " FROM posts p JOIN blogs b ON b.id = p.blog_id LEFT JOIN images i ON i.id = p.cover_image_id"
            + " WHERE ";

    public record Blog(long id, String handle, String theme, String name, String intro) {
    }

    public record Post(Blog blog, long id, String title, String summary, Instant publishedAt, String eventDate,
            String coverKey, List<String> tags) {
    }

    public record Page(List<Post> posts, String nextCursor) {
    }

    /** 마지막으로 본 글의 발행 시각과 번호 */
    public record After(Instant publishedAt, long id) {
    }

    /** 링크 공유 글에서 이미지를 볼 때 서명을 맞춰 볼 값 */
    public record SharedImage(String shareToken, String contentType) {
    }

    /** 미리보기의 머리 부분. 본문은 post가 준다. */
    public record Preview(Blog blog, String title, String eventDate, Instant publishedAt, List<String> tags) {
    }

    private final JdbcClient db;

    VisitorQueries(JdbcClient db) {
        this.db = db;
    }

    public Optional<Blog> blog(String handle) {
        return db.sql("SELECT " + BLOG_COLUMNS + " FROM blogs b WHERE b.handle = ? AND " + OPEN_BLOG)
                .param(handle)
                .query((row, n) -> blog(row))
                .optional();
    }

    /** 공개 글 목록, 발행 최신순. tagKey와 after는 null일 수 있다. */
    public Page posts(long blogId, String tagKey, After after) {
        StringBuilder sql = new StringBuilder(POSTS).append(PUBLIC).append(" AND p.blog_id = ?");
        List<Object> params = new ArrayList<>(List.of(blogId));
        if (tagKey != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM post_tags k WHERE k.post_id = p.id AND k.tag_key = ?)");
            params.add(tagKey);
        }
        if (after != null) {
            sql.append(" AND (p.published_at, p.id) < (?, ?)");
            params.add(OffsetDateTime.ofInstant(after.publishedAt(), ZoneOffset.UTC));
            params.add(after.id());
        }
        sql.append(" ORDER BY p.published_at DESC, p.id DESC LIMIT ").append(PAGE + 1);
        List<Post> found = db.sql(sql.toString()).params(params).query((row, n) -> post(row)).list();
        if (found.size() <= PAGE) {
            return new Page(found, null);
        }
        Post last = found.get(PAGE - 1);
        long micros = last.publishedAt().getEpochSecond() * 1_000_000 + last.publishedAt().getNano() / 1_000;
        return new Page(found.subList(0, PAGE), micros + "." + last.id());
    }

    public Optional<Post> publicPost(String handle, long postId) {
        return db.sql(POSTS + PUBLIC + " AND b.handle = ? AND p.id = ?")
                .params(handle, postId)
                .query((row, n) -> post(row))
                .optional();
    }

    public Optional<Post> sharedPost(String shareToken) {
        return db.sql(POSTS + UNLISTED + " AND p.share_token = ?")
                .param(shareToken)
                .query((row, n) -> post(row))
                .optional();
    }

    /** 공개 상태의 발행본이 하나라도 쓰는 이미지의 형식 */
    public Optional<String> publicImage(String imageKey) {
        return db.sql("SELECT i.content_type FROM images i WHERE i.image_key = ? AND i.state = 'READY' AND EXISTS ("
                        + "SELECT 1 FROM post_images u JOIN posts p ON p.id = u.post_id JOIN blogs b ON b.id = p.blog_id"
                        + " WHERE u.image_id = i.id AND u.in_published AND " + PUBLIC + ")")
                .param(imageKey)
                .query(String.class)
                .optional();
    }

    public Optional<SharedImage> sharedImage(String imageKey, long postId) {
        return db.sql("SELECT p.share_token, i.content_type FROM images i JOIN post_images u ON u.image_id = i.id"
                        + " JOIN posts p ON p.id = u.post_id JOIN blogs b ON b.id = p.blog_id"
                        + " WHERE i.image_key = ? AND i.state = 'READY' AND u.in_published AND p.id = ? AND " + UNLISTED)
                .params(imageKey, postId)
                .query((row, n) -> new SharedImage(row.getString("share_token"), row.getString("content_type")))
                .optional();
    }

    /** 미리보기 토큰의 글과 종류(임시저장 또는 발행본)가 쓰는 이미지 */
    public Optional<String> previewImage(String imageKey, long postId, boolean draft) {
        String used = draft ? "u.in_draft AND " + NOT_WITHDRAWN : "u.in_published AND " + PUBLISHED;
        return db.sql("SELECT i.content_type FROM images i JOIN post_images u ON u.image_id = i.id"
                        + " JOIN posts p ON p.id = u.post_id JOIN blogs b ON b.id = p.blog_id"
                        + " WHERE i.image_key = ? AND i.state = 'READY' AND p.id = ? AND " + used)
                .params(imageKey, postId)
                .query(String.class)
                .optional();
    }

    public Optional<Preview> preview(long postId, boolean draft) {
        String sql = draft
                ? "SELECT " + BLOG_COLUMNS + ", d.title, d.event_date::text AS event_date, p.published_at,"
                        + " ARRAY(SELECT jsonb_array_elements_text(d.tags_json)) AS tags"
                        + " FROM posts p JOIN blogs b ON b.id = p.blog_id JOIN post_drafts d ON d.post_id = p.id"
                        + " WHERE p.id = ? AND " + NOT_WITHDRAWN
                : "SELECT " + BLOG_COLUMNS + ", p.title, p.event_date::text AS event_date, p.published_at,"
                        + " ARRAY(SELECT tag FROM post_tags t WHERE t.post_id = p.id ORDER BY position) AS tags"
                        + " FROM posts p JOIN blogs b ON b.id = p.blog_id WHERE p.id = ? AND " + PUBLISHED;
        return db.sql(sql)
                .param(postId)
                .query((row, n) -> new Preview(blog(row), row.getString("title"), row.getString("event_date"),
                        instant(row, "published_at"), tags(row)))
                .optional();
    }

    private static Blog blog(ResultSet row) throws SQLException {
        return new Blog(row.getLong("blog_id"), row.getString("handle"), row.getString("theme"),
                row.getString("blog_name"), row.getString("blog_intro"));
    }

    private static Post post(ResultSet row) throws SQLException {
        return new Post(blog(row), row.getLong("id"), row.getString("title"), row.getString("summary"),
                instant(row, "published_at"), row.getString("event_date"), row.getString("cover_key"), tags(row));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static List<String> tags(ResultSet row) throws SQLException {
        Array tags = row.getArray("tags");
        return List.of((String[]) tags.getArray());
    }
}
