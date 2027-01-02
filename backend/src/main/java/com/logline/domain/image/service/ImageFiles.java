package com.logline.domain.image.service;

import com.logline.domain.image.converter.ImageConverter.Converted;
import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.storage.ImageStorage;
import com.logline.domain.image.storage.StorageFailure;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import org.springframework.stereotype.Component;

/**
 * 올리기의 저장소 쓰기(설계 6.1). 응답이 없으면 1초 뒤 한 번만 다시 한다. 거절은 다시 하지 않는다.
 * 거절은 처음부터, 응답 없음은 5분에 10번이면 운영자에게 알린다.
 */
@Component
class ImageFiles {

    private static final Duration PAUSE = Duration.ofSeconds(1);
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final int FAILURES_TO_ALERT = 10;

    private final ImageStorage storage;
    private final Clock clock;
    private final ArrayDeque<Instant> silences = new ArrayDeque<>();

    ImageFiles(ImageStorage storage, Clock clock) {
        this.storage = storage;
        this.clock = clock;
    }

    void write(ImageKey key, Converted image) {
        try {
            writeOnce(key.main(), image.main(), image);
            writeOnce(key.thumb(), image.thumb(), image);
        } catch (StorageFailure e) {
            report(e);
            throw e;
        }
    }

    private void writeOnce(String name, Path file, Converted image) {
        try {
            storage.write(name, file, image.type().contentType());
        } catch (StorageFailure e) {
            if (!e.noResponse()) {
                throw e;
            }
            try {
                Thread.sleep(PAUSE);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw e;
            }
            storage.write(name, file, image.type().contentType());
        }
    }

    private synchronized void report(StorageFailure failure) {
        if (!failure.noResponse()) {
            Alerts.alert("storage_write_rejected", "storage rejected a write", failure);
            return;
        }
        Instant now = clock.instant();
        silences.addLast(now);
        while (silences.peekFirst().isBefore(now.minus(WINDOW))) {
            silences.removeFirst();
        }
        if (silences.size() >= FAILURES_TO_ALERT) {
            Alerts.alert("storage_unresponsive", "storage did not respond repeatedly", failure);
            silences.clear();
        } else {
            Alerts.note("storage_write_timeout", "storage did not respond", failure);
        }
    }
}
