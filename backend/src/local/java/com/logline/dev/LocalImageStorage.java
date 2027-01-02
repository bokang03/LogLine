package com.logline.dev;

import com.logline.domain.image.storage.StorageFailure;
import com.logline.domain.image.storage.TransactionFreeStorage;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 개발 PC의 이미지 저장소(설계 7장). 저장소 맨 위의 .local/images에 둔다. */
@Component
@Profile("local")
public class LocalImageStorage extends TransactionFreeStorage {

    private static final int LIST_ATTEMPTS = 20;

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
        // Windows는 지워지는 중인 파일과 폴더에 "접근 거부"를 낸다. 권한 오류와 구별할 수 없으므로 빼지 않고
        // 처음부터 다시 읽는다. 계속 거부되면 실패다.
        for (int attempt = 1;; attempt++) {
            try {
                return walk();
            } catch (AccessDeniedException e) {
                if (attempt == LIST_ATTEMPTS) {
                    throw new StorageFailure(false, e);
                }
                LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
            } catch (IOException e) {
                throw new StorageFailure(false, e);
            }
        }
    }

    private List<StoredFile> walk() throws IOException {
        List<StoredFile> files = new ArrayList<>();
        Files.walkFileTree(root.resolve("images"), new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path path, BasicFileAttributes attributes) {
                if (attributes.isRegularFile()) {
                    String name = root.relativize(path).toString().replace('\\', '/');
                    files.add(new StoredFile(name, attributes.lastModifiedTime().toInstant()));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path path, IOException e) throws IOException {
                return skipIfGone(e);
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException e) throws IOException {
                return e == null ? FileVisitResult.CONTINUE : skipIfGone(e);
            }
        });
        return files;
    }

    /** 훑는 사이에 지워진 것만 뺀다. 다른 오류로 일부만 읽은 목록은 돌려주지 않는다. */
    private static FileVisitResult skipIfGone(IOException e) throws IOException {
        if (e instanceof NoSuchFileException) {
            return FileVisitResult.CONTINUE;
        }
        throw e;
    }
}
