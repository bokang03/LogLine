package com.logline.domain.image.service;

import com.logline.domain.image.api.ImageDownloads;
import com.logline.global.exception.rule.Rule;
import com.logline.global.exception.rule.RuleViolation;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
class DownloadImage implements ImageDownloads {

    static final String PREFIX = "logline-view-";

    private final ViewImage views;
    private final UploadImage uploads;

    DownloadImage(ViewImage views, UploadImage uploads) {
        this.views = views;
        this.uploads = uploads;
    }

    @Override
    public Optional<Path> download(String imageKey, boolean thumb) {
        uploads.requireViewTempSpace();
        Optional<ViewImage.Body> body = views.open(new ViewImage.Found(imageKey, thumb, null));
        if (body.isEmpty()) {
            return Optional.empty();
        }
        Path file = null;
        try (InputStream in = body.get().stream()) {
            file = Files.createTempFile(PREFIX, null);
            Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
            return Optional.of(file);
        } catch (IOException | RuntimeException e) {
            delete(file);
            Alerts.note("storage_read_failed", "could not read an image", e);
            throw new RuleViolation(Rule.STORAGE_UNAVAILABLE);
        }
    }

    private static void delete(Path file) {
        try {
            if (file != null) {
                Files.deleteIfExists(file);
            }
        } catch (IOException ignored) {
            // 운영체제의 임시 폴더 정리에 맡긴다.
        }
    }
}
