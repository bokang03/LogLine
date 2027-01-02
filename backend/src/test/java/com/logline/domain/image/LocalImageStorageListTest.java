package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.dev.LocalImageStorage;
import com.logline.domain.image.storage.ImageStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 목록을 읽는 동안 파일과 폴더가 지워져도 남은 파일은 모두 나온다(지시서 48). */
class LocalImageStorageListTest {

    @TempDir
    Path directory;

    @TempDir
    Path source;

    private static String name(String kind, int number, String part) {
        return "images/" + String.format("%s%021d", kind, number) + "/" + part;
    }

    @Test
    void listingWhileFilesAreDeletedNeverFailsAndKeepsEveryRemainingFile() throws Exception {
        LocalImageStorage storage = new LocalImageStorage(directory);
        Path file = Files.writeString(source.resolve("a"), "x");
        List<String> kept = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String name = name("k", i, "main");
            storage.write(name, file, "image/jpeg");
            kept.add(name);
        }

        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<Throwable> writerFailed = new AtomicReference<>();
        Thread writer = new Thread(() -> {
            try {
                for (int i = 0; !done.get(); i++) {
                    for (int key = 0; key < 20; key++) {
                        storage.write(name("g", key, "main"), file, "image/jpeg");
                        storage.write(name("g", key, "thumb"), file, "image/jpeg");
                    }
                    for (int key = 0; key < 20; key++) {
                        storage.delete(name("g", key, "main"));
                        storage.delete(name("g", key, "thumb"));
                    }
                }
            } catch (Throwable e) {
                writerFailed.set(e);
            }
        });
        writer.start();
        List<Throwable> failures = new ArrayList<>();
        int lists = 0;
        try {
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < until) {
                try {
                    assertThat(storage.list().stream().map(ImageStorage.StoredFile::name)).containsAll(kept);
                } catch (RuntimeException e) {
                    failures.add(e);
                }
                lists++;
            }
        } finally {
            done.set(true);
            writer.join();
        }
        System.out.println("lists=" + lists + " failures=" + failures.size() + " "
                + failures.stream().map(e -> String.valueOf(e.getCause() == null ? e : e.getCause()).split(":")[0])
                        .distinct().toList()
                + " writer=" + writerFailed.get());
        assertThat(failures).isEmpty();
        assertThat(lists).isGreaterThan(10);
    }
}
