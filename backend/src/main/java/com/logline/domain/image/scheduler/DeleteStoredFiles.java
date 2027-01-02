package com.logline.domain.image.scheduler;

import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.service.Alerts;
import com.logline.domain.image.storage.ImageStorage;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** 5초마다 삭제 예약을 처리한다(설계 5.5). 예약은 DB에 있으므로 다시 시작해도 이어진다. */
@Service
public class DeleteStoredFiles {

    private static final int BATCH = 100;
    private static final int ATTEMPTS_TO_ALERT = 10;

    private final ImageRepository images;
    private final ImageStorage storage;
    private final Clock clock;

    DeleteStoredFiles(ImageRepository images, ImageStorage storage, Clock clock) {
        this.images = images;
        this.storage = storage;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${logline.image.deletion-interval:5s}",
            initialDelayString = "${logline.image.deletion-interval:5s}")
    public void run() {
        List<ImageRepository.Deletion> due;
        try {
            due = images.dueDeletions(clock.instant(), BATCH);
        } catch (RuntimeException e) {
            // DB 장애는 요청 쪽에서 알린다. 5초 뒤에 다시 본다.
            Alerts.note("image_delete_skipped", "could not read scheduled deletions", e);
            return;
        }
        for (ImageRepository.Deletion deletion : due) {
            try {
                ImageKey key = new ImageKey(deletion.key());
                storage.delete(key.main());
                storage.delete(key.thumb());
                images.deletionDone(deletion.key());
            } catch (RuntimeException e) {
                int attempts = deletion.attempts() + 1;
                images.deletionFailed(deletion.key(), attempts, clock.instant().plus(delay(attempts)));
                if (attempts == ATTEMPTS_TO_ALERT) {
                    Alerts.alert("image_delete_failing", "a file could not be deleted 10 times", e);
                } else {
                    Alerts.note("image_delete_failed", "could not delete a file", e);
                }
            }
        }
    }

    private static Duration delay(int attempts) {
        return switch (attempts) {
            case 1 -> Duration.ofMinutes(1);
            case 2 -> Duration.ofMinutes(5);
            case 3 -> Duration.ofMinutes(30);
            default -> Duration.ofHours(6);
        };
    }
}
