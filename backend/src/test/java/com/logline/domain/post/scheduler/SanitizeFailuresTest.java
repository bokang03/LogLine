package com.logline.domain.post.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.logline.domain.blog.api.BlogLocks;
import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.SanitizedPost;
import com.logline.domain.post.repository.StaleBodies;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.global.util.LockRetry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class SanitizeFailuresTest {

    private Instant now = Instant.parse("2027-01-02T00:00:00Z");

    private final Clock clock = new Clock() {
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
            return now;
        }
    };

    private final SanitizeFailures failures = new SanitizeFailures(clock);

    private static List<String> lines(CapturedOutput output, String text) {
        return output.getOut().lines().filter(line -> line.contains(text)).toList();
    }

    @Test
    void everyPostIsRecordedButTheOperatorIsAlertedOnceAnHour(CapturedOutput output) {
        for (long post = 1; post <= 30; post++) {
            failures.add(post, 10);
            failures.add(post, 10);
        }

        assertThat(lines(output, "stored body could not be sanitized again")).hasSize(30);
        assertThat(lines(output, "some stored bodies failed")).hasSize(1);
        assertThat(lines(output, "some stored bodies failed").getFirst()).contains("count", "1", "examplePostId");

        failures.flush();
        assertThat(lines(output, "some stored bodies failed")).hasSize(1);

        now = now.plus(Duration.ofHours(1));
        failures.flush();
        failures.flush();

        assertThat(lines(output, "some stored bodies failed")).hasSize(2);
        assertThat(lines(output, "some stored bodies failed").getLast()).contains("29", "30");
    }

    @Test
    void refusedSavesAreBundledSeparately(CapturedOutput output) {
        failures.add(1, 10);
        for (int i = 0; i < 20; i++) {
            failures.rejected(i == 0 ? null : 7L, 100);
        }

        assertThat(lines(output, "body was refused while saving")).hasSize(20);
        assertThat(lines(output, "some saves were refused")).hasSize(1);
        assertThat(lines(output, "some stored bodies failed")).hasSize(1);
    }

    /** 지시서 34의 1장 2. 발행본 조회가 실패해도 임시저장은 처리하고, 다음 번에 다시 한다. */
    @Test
    void aFailedQueryDoesNotStopTheOtherOne(CapturedOutput output) {
        BodySanitizer sanitizer = mock(BodySanitizer.class);
        StaleBodies bodies = mock(StaleBodies.class);
        LockRetry transactions = mock(LockRetry.class);
        SanitizedBody clean = new SanitizedBody("<p>a</p>", 1);
        when(sanitizer.version()).thenReturn(1);
        when(sanitizer.resanitize(any())).thenReturn(new SanitizedPost(clean, "a", "a", List.of(), List.of()));
        when(bodies.published(any(Integer.class), any(), any(Integer.class)))
                .thenThrow(new IllegalStateException("password=secret"));
        when(bodies.drafts(any(Integer.class), any(), any(Integer.class)))
                .thenReturn(List.of(new StaleBodies.StaleBody(3, 4, "<p>a</p>")));
        when(transactions.inTransaction(any())).thenAnswer(call -> ((Supplier<?>) call.getArgument(0)).get());
        when(bodies.replaceDraft(any(), any())).thenReturn(true);
        ResanitizeBodies job = new ResanitizeBodies(sanitizer, bodies, mock(BlogLocks.class), transactions,
                failures);

        assertThat(job.run()).isEqualTo(1);
        assertThat(job.run()).isEqualTo(1);

        assertThat(lines(output, "resanitize_query_failed")).hasSize(2);
        assertThat(output.getOut()).doesNotContain("password=secret");
    }
}
