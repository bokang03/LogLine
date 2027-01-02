package com.logline;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.image.domain.ImageStorage;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

/**
 * 이미지 시험의 바탕. 실제 DB와 실제 저장소 구현을 쓰고, 저장소 앞에 고장을 넣는 자리만 둔다.
 * 배경 작업은 시험이 직접 부르도록 간격을 길게 둔다.
 */
@Import(ImageTestBase.Faults.class)
@TestPropertySource(properties = {
    "logline.image.deletion-interval=1h",
    "logline.image.cleanup-initial-delay=1h"
})
abstract class ImageTestBase extends AccountTestBase {

    /** 하위 클래스가 등록하는 실제 저장소의 빈 이름 */
    static final String REAL = "realStorage";

    @TestConfiguration(proxyBeanMethods = false)
    static class Faults {

        @Bean
        @Primary
        FaultyStorage faultyStorage(java.util.Map<String, ImageStorage> storages) {
            return new FaultyStorage(storages.get(REAL));
        }

        @Bean
        @Primary
        Clock imageClock() {
            return new Clock() {
                @Override
                public ZoneId getZone() {
                    return ZoneOffset.UTC;
                }

                @Override
                public Clock withZone(ZoneId zone) {
                    return this;
                }

                @Override
                public Instant instant() {
                    return Instant.now().plusMillis(SHIFT.get());
                }
            };
        }
    }

    /** 이미지 쪽 시계만 앞으로 옮긴다. 시험마다 0에서 시작한다. */
    static final AtomicLong SHIFT = new AtomicLong();

    static final class FaultyStorage implements ImageStorage {

        final ImageStorage real;
        final List<String> written = new CopyOnWriteArrayList<>();
        volatile Consumer<String> beforeWrite = name -> { };
        volatile boolean failDeletes;
        volatile Consumer<String> beforeRead = name -> { };
        /** 읽으려고 열고 아직 닫지 않은 저장소 연결 */
        final java.util.concurrent.atomic.AtomicInteger openReads = new java.util.concurrent.atomic.AtomicInteger();

        FaultyStorage(ImageStorage real) {
            this.real = real;
        }

        void reset() {
            written.clear();
            beforeWrite = name -> { };
            failDeletes = false;
            beforeRead = name -> { };
        }

        @Override
        public void write(String name, Path file, String contentType) {
            beforeWrite.accept(name);
            real.write(name, file, contentType);
            written.add(name);
        }

        @Override
        public Optional<Content> read(String name) {
            beforeRead.accept(name);
            return real.read(name).map(content -> {
                openReads.incrementAndGet();
                return new Content(new java.io.FilterInputStream(content.stream()) {
                    private boolean closed;

                    @Override
                    public void close() throws java.io.IOException {
                        if (!closed) {
                            closed = true;
                            openReads.decrementAndGet();
                        }
                        super.close();
                    }
                }, content.length());
            });
        }

        @Override
        public void delete(String name) {
            if (failDeletes) {
                throw new com.logline.image.domain.StorageFailure(false, null);
            }
            real.delete(name);
        }

        @Override
        public List<StoredFile> list() {
            return real.list();
        }
    }

    @Autowired
    FaultyStorage storage;

    @TempDir
    Path files;

    @BeforeEach
    void emptyImages() {
        SHIFT.set(0);
        storage.reset();
        storage.real.list().forEach(file -> storage.real.delete(file.name()));
        db.sql("TRUNCATE object_deletions").update();
    }

    static void advance(Duration duration) {
        SHIFT.addAndGet(duration.toMillis());
    }

    /** 올리고 성공을 확인한 뒤 응답을 돌려준다. */
    JsonNode uploaded(ApiClient client, byte[] content) throws IOException, InterruptedException {
        HttpResponse<String> response = client.upload(TestImages.file(files, content));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return ApiClient.json(response);
    }

    long usedBytes(String handle) {
        return db.sql("SELECT image_bytes FROM blogs WHERE handle = ?").param(handle).query(Long.class).single();
    }

    long sumOfImages(String handle) {
        return db.sql("SELECT COALESCE(sum(i.total_bytes), 0) FROM images i JOIN blogs b ON b.id = i.blog_id"
                + " WHERE b.handle = ?").param(handle).query(Long.class).single();
    }

    int storedFiles() {
        return storage.real.list().size();
    }

    static byte[] jpeg() {
        return TestImages.encode(TestImages.picture(40, 20), "jpeg");
    }
}
