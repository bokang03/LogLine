package com.logline.domain.image.service;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.image.converter.ImageConverter;
import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.scheduler.CleanUpImages;
import com.logline.domain.image.storage.TempSpace;
import com.logline.global.exception.rule.Quota;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.util.ConversionTurns;
import com.logline.global.util.LockRetry;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * 설계 5.1. 예약(DB) → 저장소 쓰기(DB 연결 없음) → 확정(DB)의 세 단계다.
 * 중간에 서버가 멈추면 PENDING 행이 남고 1시간 뒤 정리가 지운다.
 */
@Service
public class UploadImage {

    public record Uploaded(String key, int width, int height, long usedBytes, long quotaBytes) {
    }

    private static final long MIN_UPLOAD_TEMP_BYTES = 1L << 30;
    private static final long MIN_VIEW_TEMP_BYTES = 200L << 20;
    private static final int CONCURRENT = 2;
    private static final Duration TEMP_ALERT_EVERY = Duration.ofMinutes(5);
    private static final long TURN_WAIT_MILLIS = 10_000;

    private final ImageRepository images;
    private final ImageConverter converter;
    private final ImageFiles files;
    private final TempSpace temp;
    private final BlogOwners owners;
    private final BlogLocks locks;
    private final CleanUpImages cleanUp;
    private final LockRetry retry;
    private final Clock clock;
    private final AtomicReference<Instant> uploadTempAlerted = new AtomicReference<>(Instant.MIN);
    private final AtomicReference<Instant> viewTempAlerted = new AtomicReference<>(Instant.MIN);
    private final ConversionTurns turns = new ConversionTurns(CONCURRENT, TURN_WAIT_MILLIS);

    UploadImage(ImageRepository images, ImageConverter converter, ImageFiles files, TempSpace temp,
            BlogOwners owners, BlogLocks locks, CleanUpImages cleanUp, LockRetry retry, Clock clock) {
        this.images = images;
        this.converter = converter;
        this.files = files;
        this.temp = temp;
        this.owners = owners;
        this.locks = locks;
        this.cleanUp = cleanUp;
        this.retry = retry;
        this.clock = clock;
    }

    /** 파일을 받기 전에 확인한다. */
    public void requireTempSpace() {
        requireTempSpace(MIN_UPLOAD_TEMP_BYTES, "upload", uploadTempAlerted);
    }

    /** 방문자에게 보낼 이미지를 받기 전에 확인한다. 올리기보다 작은 공간으로 된다(설계 6.1). */
    void requireViewTempSpace() {
        requireTempSpace(MIN_VIEW_TEMP_BYTES, "view", viewTempAlerted);
    }

    private void requireTempSpace(long needed, String use, AtomicReference<Instant> alerted) {
        if (temp.usableBytes() < needed) {
            alertTempSpace(use, alerted);
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        }
    }

    /** 알림은 올리기와 보기마다 5분에 한 번만 낸다. */
    private void alertTempSpace(String use, AtomicReference<Instant> alerted) {
        Instant now = clock.instant();
        Instant last = alerted.get();
        if (!now.isBefore(last.equals(Instant.MIN) ? last : last.plus(TEMP_ALERT_EVERY))
                && alerted.compareAndSet(last, now)) {
            Alerts.tempSpaceLow(use);
        }
    }

    /** 블로그가 없으면(방금 탈퇴) 빈 값. */
    public Optional<Uploaded> upload(long memberId, InputStream body) {
        Optional<Long> blogId = owners.idOfOwner(memberId);
        if (blogId.isEmpty()) {
            return Optional.empty();
        }
        Path directory = null;
        try {
            directory = Files.createTempDirectory("logline-upload-");
            Path source = directory.resolve("source");
            Files.copy(body, source);
            return store(blogId.get(), convert(memberId, source, directory));
        } catch (IOException e) {
            Alerts.alert("temp_write_failed", "could not write temporary files", e);
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        } finally {
            delete(directory);
        }
    }

    /** 형식과 픽셀 한도는 차례를 기다리기 전에 본다. 해독은 동시에 2장, 한 회원은 1장만 한다. */
    private ImageConverter.Converted convert(long memberId, Path source, Path directory) throws IOException {
        ImageConverter.Inspected inspected = converter.inspect(source);
        try (ConversionTurns.Turn turn = turns.acquire(memberId)) {
            if (turn == null) {
                throw new RuleViolation(Rule.BUSY);
            }
            return converter.convert(inspected, directory);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuleViolation(Rule.BUSY);
        } catch (OutOfMemoryError e) {
            Alerts.alert("image_out_of_memory", "ran out of memory while converting an image", e);
            throw new RuleViolation(Rule.BUSY);
        }
    }

    private Optional<Uploaded> store(long blogId, ImageConverter.Converted image) throws IOException {
        long bytes = Files.size(image.main()) + Files.size(image.thumb());
        ImageKey key = ImageKey.random();
        if (!reserve(blogId, key, image, bytes)) {
            cleanUp.removeOf(blogId);
            if (!reserve(blogId, key, image, bytes)) {
                Optional<Long> used = images.usedBytes(blogId);
                if (used.isEmpty()) {
                    return Optional.empty();
                }
                throw new RuleViolation(Rule.QUOTA_EXCEEDED,
                        Map.of("usedBytes", used.get(), "quotaBytes", Quota.IMAGE_BYTES));
            }
        }
        try {
            files.write(key, image);
        } catch (RuntimeException e) {
            revert(blogId, key);
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        }
        boolean ready = retry.inTransaction(() -> {
            locks.lock(blogId);
            if (images.markReady(key)) {
                return true;
            }
            // 쓰는 동안 탈퇴 등으로 행이 없어졌다. 방금 쓴 파일을 지우게 한다.
            images.scheduleDeletion(key.value(), clock.instant());
            return false;
        });
        if (!ready) {
            return Optional.empty();
        }
        return images.usedBytes(blogId)
                .map(used -> new Uploaded(key.value(), image.width(), image.height(), used, Quota.IMAGE_BYTES));
    }

    private boolean reserve(long blogId, ImageKey key, ImageConverter.Converted image, long bytes) {
        return retry.inTransaction(() -> {
            locks.lock(blogId);
            if (!images.reserve(blogId, bytes, Quota.IMAGE_BYTES)) {
                return false;
            }
            images.insertPending(blogId, key, image.type(), image.width(), image.height(), bytes,
                    clock.instant());
            return true;
        });
    }

    /** 행을 지우면 같은 트랜잭션에서 용량이 돌아오고 쓰다 만 파일의 삭제가 예약된다(DB 트리거). */
    private void revert(long blogId, ImageKey key) {
        try {
            retry.inTransaction(() -> {
                locks.lock(blogId);
                images.delete(key);
                return null;
            });
        } catch (RuntimeException e) {
            Alerts.note("image_revert_failed", "the hourly cleanup will remove the pending image", e);
        }
    }

    private static void delete(Path directory) {
        if (directory == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        } catch (IOException e) {
            Alerts.alert("temp_delete_failed", "could not delete temporary files", e);
        }
    }
}
