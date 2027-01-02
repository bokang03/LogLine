package com.logline.domain.image.repository;

import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.enums.ImageType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** images, post_images, object_deletions, blogs.image_bytes. */
public interface ImageRepository {

    record Stored(long id, ImageKey key, String contentType) {
    }

    record Deletion(String key, int attempts) {
    }

    /** 한 문장으로 용량을 예약한다. 한도를 넘거나 블로그가 없으면 false. */
    boolean reserve(long blogId, long bytes, long quota);

    void insertPending(long blogId, ImageKey key, ImageType type, int width, int height, long bytes, Instant now);

    /** 행이 없으면 false. */
    boolean markReady(ImageKey key);

    /** 행을 지운다. DB의 트리거가 용량을 돌려주고 파일 삭제를 예약한다. */
    void delete(ImageKey key);

    Optional<Long> usedBytes(long blogId);

    Optional<Stored> findReady(long blogId, ImageKey key);

    // 글이 쓰는 이미지

    /** 이 블로그의 READY 이미지 중 키가 같은 것. 키에서 번호로. */
    Map<String, Long> readyIds(long blogId, Collection<String> keys);

    /** 글의 연결을 바꾸고, 영향받은 이미지의 unused_since를 맞춘다. 값은 {발행본, 임시저장}. */
    void replaceLinks(long postId, Map<Long, boolean[]> links, Instant now);

    Set<Long> imagesOf(long postId);

    /** 발행본이 쓰는 이미지 */
    Set<Long> publishedImages(long postId);

    /** 준 것 중 어떤 글도 쓰지 않는 이미지를 지운다. */
    void deleteUnused(long blogId, Collection<Long> imageIds);

    // 정리

    List<Long> blogsWithRemovable(Instant unusedBefore, Instant pendingBefore);

    /** 어떤 글에서도 쓰지 않은 지 오래된 것과 올리다 만 것을 지운다. */
    int deleteRemovable(long blogId, Instant unusedBefore, Instant pendingBefore);

    // 파일 삭제

    void scheduleDeletion(String key, Instant at);

    List<Deletion> dueDeletions(Instant now, int limit);

    void deletionDone(String key);

    void deletionFailed(String key, int attempts, Instant nextAttempt);

    // 주간 비교

    Set<String> allKeys();

    Set<String> keysAwaitingDeletion();

    /** 그 시각 전에 만든 READY 이미지의 키 */
    Set<String> readyKeysCreatedBefore(Instant before);

    List<Long> blogsWithWrongUsage();

    /** 실제 합으로 고치고 (전, 후)를 돌려준다. */
    long[] fixUsage(long blogId);
}
