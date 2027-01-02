package com.logline.domain.image.service;

import com.logline.domain.blog.api.BlogOwners;
import com.logline.domain.image.entity.ImageKey;
import com.logline.domain.image.repository.ImageRepository;
import com.logline.domain.image.storage.ImageStorage;
import com.logline.domain.image.storage.StorageFailure;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 주인에게 이미지를 보낸다(설계 5.4). 저장소 주소는 밖으로 내보내지 않는다. */
@Service
public class ViewImage {

    public record Found(String key, boolean thumb, String contentType) {
    }

    public record Body(InputStream stream, long length) {
    }

    private static final Duration ALERT_INTERVAL = Duration.ofHours(1);
    private static final int REMEMBERED = 1_000;

    private final ImageRepository images;
    private final ImageStorage storage;
    private final BlogOwners owners;
    private final Clock clock;
    private final Map<String, Instant> alerted = new LinkedHashMap<>();

    ViewImage(ImageRepository images, ImageStorage storage, BlogOwners owners, Clock clock) {
        this.images = images;
        this.storage = storage;
        this.owners = owners;
        this.clock = clock;
    }

    /** 없는 이미지와 남의 이미지는 똑같이 빈 값이다. */
    public Optional<Found> find(long memberId, String key, boolean thumb) {
        if (!ImageKey.isValid(key)) {
            return Optional.empty();
        }
        return owners.idOfOwner(memberId)
                .flatMap(blogId -> images.findReady(blogId, new ImageKey(key)))
                .map(image -> new Found(key, thumb, image.contentType()));
    }

    /** 저장소에 파일이 없으면 빈 값. */
    public Optional<Body> open(Found image) {
        ImageKey key = new ImageKey(image.key());
        try {
            Optional<ImageStorage.Content> content = storage.read(image.thumb() ? key.thumb() : key.main());
            if (content.isEmpty()) {
                reportMissing(image.key());
            }
            return content.map(c -> new Body(c.stream(), c.length()));
        } catch (StorageFailure e) {
            Alerts.note("storage_read_failed", "could not read an image", e);
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        }
    }

    /** 이미지마다 1시간에 한 번만 알린다. */
    private synchronized void reportMissing(String key) {
        Instant now = clock.instant();
        Instant last = alerted.get(key);
        if (last != null && now.isBefore(last.plus(ALERT_INTERVAL))) {
            return;
        }
        alerted.remove(key);
        alerted.put(key, now);
        if (alerted.size() > REMEMBERED) {
            alerted.remove(alerted.keySet().iterator().next());
        }
        Alerts.alert("image_file_missing", "an image file is missing in storage: " + key, null);
    }
}
