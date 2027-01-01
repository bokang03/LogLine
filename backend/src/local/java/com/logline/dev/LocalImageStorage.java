package com.logline.dev;

import com.logline.image.domain.StorageFailure;
import com.logline.image.infrastructure.TransactionFreeStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 개발 PC의 이미지 저장소(설계 7장). 저장소 맨 위의 .local/images에 둔다. */
@Component
@Profile("local")
public class LocalImageStorage extends TransactionFreeStorage {

    private final Path root;

    public LocalImageStorage(@Value("${logline.image.local-dir:.local/images}") Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    @Override
    protected void put(String name, Path file, String contentType) {
        try {
            Path target = root.resolve(name);
            Files.createDirectories(target.getParent());
            Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new StorageFailure(false, e);
        }
    }

    @Override
    protected Optional<Content> get(String name) {
        try {
            Path file = root.resolve(name);
            long size = Files.size(file);
            return Optional.of(new Content(Files.newInputStream(file), size));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            throw new StorageFailure(false, e);
        }
    }

    @Override
    protected void remove(String name) {
        try {
            Path file = root.resolve(name);
            Files.deleteIfExists(file);
            // 비게 된 키 폴더도 지운다.
            try (Stream<Path> rest = Files.list(file.getParent())) {
                if (rest.findAny().isPresent()) {
                    return;
                }
            }
            Files.deleteIfExists(file.getParent());
        } catch (NoSuchFileException e) {
            // 이미 없다.
        } catch (IOException e) {
            throw new StorageFailure(false, e);
        }
    }

    @Override
    protected List<StoredFile> all() {
        Path images = root.resolve("images");
        if (!Files.isDirectory(images)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.walk(images)) {
            List<StoredFile> files = new ArrayList<>();
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                String name = root.relativize(path).toString().replace('\\', '/');
                if (isObjectName(name)) {
                    files.add(new StoredFile(name, Files.getLastModifiedTime(path).toInstant()));
                }
            }
            return files;
        } catch (IOException e) {
            throw new StorageFailure(false, e);
        }
    }
}
