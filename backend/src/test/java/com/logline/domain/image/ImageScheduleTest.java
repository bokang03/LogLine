package com.logline.domain.image;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.dev.LocalImageStorage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.TestPropertySource;

/** 정리와 삭제는 서버가 켜진 동안 스스로 돈다. 한 건의 실패가 나머지를 막지 않는다. */
@Import(ImageScheduleTest.Storage.class)
@TestPropertySource(properties = {
    "logline.image.deletion-interval=200ms",
    "logline.image.cleanup-interval=200ms",
    "logline.image.cleanup-initial-delay=200ms"
})
class ImageScheduleTest extends ImageTestBase {

    @TestConfiguration(proxyBeanMethods = false)
    static class Storage {

        @Bean(REAL)
        LocalImageStorage realStorage() throws IOException {
            Path directory = Files.createTempDirectory("logline-schedule-test-");
            directory.toFile().deleteOnExit();
            return new LocalImageStorage(directory);
        }
    }

    @Autowired
    ThreadPoolTaskScheduler scheduler;

    @Test
    void backgroundJobsHaveFourThreads() {
        assertThat(scheduler.getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);
    }

    @Test
    void jobsRunByThemselvesAndABadEntryBlocksNothing() throws Exception {
        ApiClient client = member("subject-1", "writer");
        uploaded(client, jpeg());
        // 처리할 수 없는 예약이 맨 앞에 있다.
        db.sql("INSERT INTO object_deletions (image_key, next_attempt_at) VALUES ('bad', now() - interval '1 day')")
                .update();
        // 올리다 만 지 1시간이 넘은 행
        db.sql("UPDATE images SET state = 'PENDING', created_at = now() - interval '2 hours'").update();

        await(() -> count("images") == 0);
        // PENDING의 파일은 10분 뒤에 지운다.
        advance(Duration.ofMinutes(11));
        // 파일을 지운 뒤에 예약 행을 지우므로 둘 다 기다린다.
        await(() -> storedFiles() == 0 && count("object_deletions") == 1);

        assertThat(db.sql("SELECT image_key FROM object_deletions").query(String.class).list())
                .containsExactly("bad");
        assertThat(usedBytes("writer")).isZero();
    }

    private static void await(BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!done.getAsBoolean()) {
            assertThat(System.nanoTime()).as("10초 안에 배경 작업이 끝나야 한다").isLessThan(deadline);
            Thread.sleep(100);
        }
    }
}
