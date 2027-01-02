package com.logline.image.infrastructure;

import com.logline.image.domain.ImageKey;
import com.logline.image.domain.ImageRepository;
import com.logline.image.domain.ImageType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcImageRepository implements ImageRepository {

    private static final String REMOVABLE = "((state = 'READY' AND unused_since < :unused"
            + " AND NOT EXISTS (SELECT 1 FROM post_images p WHERE p.image_id = images.id))"
            + " OR (state = 'PENDING' AND created_at < :pending))";

    private final JdbcClient db;

    JdbcImageRepository(JdbcClient db) {
        this.db = db;
    }

    @Override
    public boolean reserve(long blogId, long bytes, long quota) {
        return db.sql("UPDATE blogs SET image_bytes = image_bytes + :size"
                        + " WHERE id = :blogId AND image_bytes + :size <= :quota")
                .param("size", bytes).param("blogId", blogId).param("quota", quota)
                .update() == 1;
    }

    @Override
    public void insertPending(long blogId, ImageKey key, ImageType type, int width, int height, long bytes,
            Instant now) {
        db.sql("INSERT INTO images (blog_id, image_key, content_type, width, height, total_bytes,"
                        + " created_at, unused_since) VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                .params(blogId, key.value(), type.contentType(), width, height, bytes,
                        Timestamp.from(now), Timestamp.from(now))
                .update();
    }

    @Override
    public boolean markReady(ImageKey key) {
        return db.sql("UPDATE images SET state = 'READY' WHERE image_key = ?").param(key.value()).update() == 1;
    }

    @Override
    public void delete(ImageKey key) {
        db.sql("DELETE FROM images WHERE image_key = ?").param(key.value()).update();
    }

    @Override
    public Optional<Long> usedBytes(long blogId) {
        return db.sql("SELECT image_bytes FROM blogs WHERE id = ?").param(blogId).query(Long.class).optional();
    }

    @Override
    public Optional<Stored> findReady(long blogId, ImageKey key) {
        return db.sql("SELECT id, content_type FROM images WHERE blog_id = ? AND image_key = ? AND state = 'READY'")
                .params(blogId, key.value())
                .query((row, number) -> new Stored(row.getLong("id"), key, row.getString("content_type")))
                .optional();
    }

    @Override
    public Map<String, Long> readyIds(long blogId, Collection<String> keys) {
        Map<String, Long> ids = new HashMap<>();
        if (keys.isEmpty()) {
            return ids;
        }
        db.sql("SELECT image_key, id FROM images WHERE blog_id = :blogId AND state = 'READY' AND image_key IN (:keys)")
                .param("blogId", blogId).param("keys", keys)
                .query(row -> {
                    ids.put(row.getString("image_key"), row.getLong("id"));
                });
        return ids;
    }

    @Override
    public void replaceLinks(long postId, Map<Long, boolean[]> links, Instant now) {
        Set<Long> affected = new LinkedHashSet<>(
                db.sql("DELETE FROM post_images WHERE post_id = ? RETURNING image_id")
                        .param(postId).query(Long.class).list());
        links.forEach((imageId, flags) -> db
                .sql("INSERT INTO post_images (post_id, image_id, in_published, in_draft) VALUES (?, ?, ?, ?)")
                .params(postId, imageId, flags[0], flags[1])
                .update());
        affected.addAll(links.keySet());
        if (affected.isEmpty()) {
            return;
        }
        db.sql("UPDATE images SET unused_since = CASE"
                        + " WHEN EXISTS (SELECT 1 FROM post_images p WHERE p.image_id = images.id) THEN NULL"
                        + " ELSE COALESCE(unused_since, :now) END WHERE id IN (:ids)")
                .param("now", Timestamp.from(now)).param("ids", affected)
                .update();
    }

    @Override
    public Set<Long> imagesOf(long postId) {
        return new HashSet<>(db.sql("SELECT image_id FROM post_images WHERE post_id = ?")
                .param(postId).query(Long.class).list());
    }

    @Override
    public Set<Long> publishedImages(long postId) {
        return new HashSet<>(db.sql("SELECT image_id FROM post_images WHERE post_id = ? AND in_published")
                .param(postId).query(Long.class).list());
    }

    @Override
    public void deleteUnused(long blogId, Collection<Long> imageIds) {
        if (imageIds.isEmpty()) {
            return;
        }
        db.sql("DELETE FROM images WHERE blog_id = :blogId AND id IN (:ids)"
                        + " AND NOT EXISTS (SELECT 1 FROM post_images p WHERE p.image_id = images.id)")
                .param("blogId", blogId).param("ids", imageIds)
                .update();
    }

    @Override
    public List<Long> blogsWithRemovable(Instant unusedBefore, Instant pendingBefore) {
        return db.sql("SELECT DISTINCT blog_id FROM images WHERE " + REMOVABLE)
                .param("unused", Timestamp.from(unusedBefore)).param("pending", Timestamp.from(pendingBefore))
                .query(Long.class).list();
    }

    @Override
    public int deleteRemovable(long blogId, Instant unusedBefore, Instant pendingBefore) {
        return db.sql("DELETE FROM images WHERE blog_id = :blogId AND " + REMOVABLE)
                .param("blogId", blogId)
                .param("unused", Timestamp.from(unusedBefore)).param("pending", Timestamp.from(pendingBefore))
                .update();
    }

    @Override
    public void scheduleDeletion(String key, Instant at) {
        db.sql("INSERT INTO object_deletions (image_key, next_attempt_at) VALUES (?, ?)"
                        + " ON CONFLICT (image_key) DO UPDATE SET next_attempt_at = EXCLUDED.next_attempt_at")
                .params(key, Timestamp.from(at))
                .update();
    }

    @Override
    public List<Deletion> dueDeletions(Instant now, int limit) {
        return db.sql("SELECT image_key, attempts FROM object_deletions WHERE next_attempt_at <= ?"
                        + " ORDER BY next_attempt_at LIMIT ?")
                .params(Timestamp.from(now), limit)
                .query((row, number) -> new Deletion(row.getString("image_key"), row.getInt("attempts")))
                .list();
    }

    @Override
    public void deletionDone(String key) {
        db.sql("DELETE FROM object_deletions WHERE image_key = ?").param(key).update();
    }

    @Override
    public void deletionFailed(String key, int attempts, Instant nextAttempt) {
        db.sql("UPDATE object_deletions SET attempts = ?, next_attempt_at = ? WHERE image_key = ?")
                .params(attempts, Timestamp.from(nextAttempt), key)
                .update();
    }

    @Override
    public Set<String> allKeys() {
        return new HashSet<>(db.sql("SELECT image_key FROM images").query(String.class).list());
    }

    @Override
    public Set<String> keysAwaitingDeletion() {
        return new HashSet<>(db.sql("SELECT image_key FROM object_deletions").query(String.class).list());
    }

    @Override
    public Set<String> readyKeysCreatedBefore(Instant before) {
        return new HashSet<>(db.sql("SELECT image_key FROM images WHERE state = 'READY' AND created_at < ?")
                .param(Timestamp.from(before)).query(String.class).list());
    }

    @Override
    public List<Long> blogsWithWrongUsage() {
        return db.sql("SELECT b.id FROM blogs b WHERE b.image_bytes <>"
                        + " (SELECT COALESCE(sum(i.total_bytes), 0) FROM images i WHERE i.blog_id = b.id)")
                .query(Long.class).list();
    }

    @Override
    public long[] fixUsage(long blogId) {
        long before = usedBytes(blogId).orElse(0L);
        long after = db.sql("UPDATE blogs SET image_bytes ="
                        + " (SELECT COALESCE(sum(total_bytes), 0) FROM images WHERE blog_id = blogs.id)"
                        + " WHERE id = ? RETURNING image_bytes")
                .param(blogId).query(Long.class).optional().orElse(0L);
        return new long[] {before, after};
    }
}
