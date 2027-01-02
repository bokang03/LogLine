package com.logline.domain.image.scheduler;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.service.Alerts;
import com.logline.domain.image.storage.ImageStorage;
import com.logline.global.util.LockRetry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 매주 월요일 05:00(KST)에 저장소와 DB를 비교한다(설계 5.5). */
@Service
public class ReconcileStorage {

    public record Result(int scheduled, int orphans, int missing, int fixed) {
    }

    private static final Logger log = LoggerFactory.getLogger(ReconcileStorage.class);
    private static final Duration ORPHAN_AGE = Duration.ofHours(24);
    private static final Duration SETTLED = Duration.ofHours(1);
    private static final int MAX_ORPHANS = 100;

    private final ImageRepository images;
    private final ImageStorage storage;
    private final BlogLocks locks;
    private final LockRetry retry;
    private final Clock clock;

    ReconcileStorage(ImageRepository images, ImageStorage storage, BlogLocks locks, LockRetry retry, Clock clock) {
        this.images = images;
        this.storage = storage;
        this.locks = locks;
        this.retry = retry;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 5 * * MON", zone = "Asia/Seoul")
    public void weekly() {
        try {
            run();
        } catch (RuntimeException e) {
            Alerts.alert("image_reconcile_failed", "could not compare storage with the database", e);
        }
    }

    public Result run() {
        Instant started = clock.instant();
        // 순서가 중요하다. 저장소 목록을 먼저 읽고 DB를 나중에 읽는다. 올리기는 행을 먼저 저장하고
        // 파일을 쓰므로, 목록에 보이는 파일의 행은 뒤에 읽는 DB에 이미 있다. 거꾸로 읽으면 그 사이에
        // 올린 파일을 주인 없는 파일로 보고 지운다.
        List<ImageStorage.StoredFile> files = storage.list();
        Set<String> rows = images.allKeys();
        rows.addAll(images.keysAwaitingDeletion());

        List<ImageStorage.StoredFile> orphans = files.stream()
                .filter(file -> !rows.contains(keyOf(file.name())))
                .filter(file -> file.modified().isBefore(started.minus(ORPHAN_AGE)))
                .toList();
        int scheduled = 0;
        if (orphans.size() > MAX_ORPHANS || orphans.size() * 100L > files.size()) {
            Alerts.alert("image_orphans_not_deleted",
                    "too many files without a row, nothing deleted: " + orphans.size() + " of " + files.size(), null);
        } else {
            for (String key : orphans.stream().map(file -> keyOf(file.name()))
                    .filter(ImageKey::isValid).distinct().toList()) {
                images.scheduleDeletion(key, started);
                scheduled++;
            }
        }

        Set<String> names = new HashSet<>();
        files.forEach(file -> names.add(file.name()));
        // 목록을 읽는 동안 올라온 것을 빠졌다고 보지 않도록 1시간 전에 만든 것만 본다.
        List<String> missing = images.readyKeysCreatedBefore(started.minus(SETTLED)).stream()
                .filter(key -> {
                    ImageKey image = new ImageKey(key);
                    return !names.contains(image.main()) || !names.contains(image.thumb());
                })
                .toList();
        if (!missing.isEmpty()) {
            Alerts.alert("image_files_missing", "rows without files, kept: " + missing.size()
                    + ", first: " + missing.getFirst(), null);
        }

        int fixed = 0;
        for (long blogId : images.blogsWithWrongUsage()) {
            long[] change = retry.inTransaction(() -> {
                locks.lock(blogId);
                return images.fixUsage(blogId);
            });
            log.atWarn().addKeyValue("event", "image_usage_fixed").addKeyValue("before", change[0])
                    .addKeyValue("after", change[1]).log("usage did not match the sum of images");
            fixed++;
        }
        return new Result(scheduled, orphans.size(), missing.size(), fixed);
    }

    private static String keyOf(String name) {
        String[] parts = name.split("/");
        return parts.length == 3 ? parts[1] : name;
    }
}
