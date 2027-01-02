package com.logline.domain.post;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.domain.account.AccountTestBase;
import com.logline.domain.post.entity.SanitizedBody;
import com.logline.domain.post.entity.StoredBody;
import com.logline.domain.post.repository.StaleBodies;
import com.logline.domain.post.sanitizer.BodySanitizer;
import com.logline.domain.post.scheduler.ResanitizeBodies;
import com.logline.domain.post.service.ShownBodies;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** 규칙 버전(설계 4.2): 옛 글 보기와 배경 작업. 시험이 직접 돌린다. */
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(properties = "logline.post.resanitize-interval=1h")
class StaleBodyTest extends AccountTestBase {

    private static final String OLD = "<p onclick=x()>옛 <script>alert(1)</script>글</p>";
    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAA";

    @Autowired
    ResanitizeBodies job;

    @Autowired
    ShownBodies shown;

    @Autowired
    StaleBodies stale;

    @Autowired
    BodySanitizer sanitizer;

    @Autowired
    TransactionTemplate transaction;

    private long blog() throws Exception {
        member("subject-1", "writer");
        return db.sql("SELECT id FROM blogs").query(Long.class).single();
    }

    private long post(long blogId, String body, int version) {
        return db.sql("""
                INSERT INTO posts (blog_id, client_key, state, mode, title, body_html, sanitizer_version, body_search,
                    title_search, tags_search, summary, published_at, edited_at, version, updated_at)
                VALUES (:blog, :key, 'PUBLISHED', 'HTML', '제목', :body, :version, 'old', '제목', '', 'old',
                    '2026-01-01', '2026-01-02', 7, '2026-01-03') RETURNING id""")
                .param("blog", blogId).param("key", UUID.randomUUID()).param("body", body).param("version", version)
                .query(Long.class).single();
    }

    private void draft(long postId, String body, int version) {
        db.sql("INSERT INTO post_drafts (post_id, mode, body_html, sanitizer_version, saved_at) "
                        + "VALUES (:id, 'HTML', :body, :version, '2026-01-04')")
                .param("id", postId).param("body", body).param("version", version).update();
    }

    /** 지시서 34의 1장 3. 실패한 글 5,000개, 전체 10,000개일 때 조회 시간. */
    @Test
    void skippingFiveThousandFailedPostsStaysFast() throws Exception {
        long blog = blog();
        db.sql("""
                INSERT INTO posts (blog_id, client_key, state, mode, title, body_html, sanitizer_version, body_search,
                    title_search, tags_search, summary, published_at)
                SELECT :blog, gen_random_uuid(), 'PUBLISHED', 'HTML', '제목', '<p>' || repeat('가', 300) || '</p>',
                    CASE WHEN n % 2 = 0 THEN 0 ELSE :version END, '', '', '', '', now()
                FROM generate_series(1, 10000) n""")
                .param("blog", blog).param("version", sanitizer.version()).update();
        db.sql("INSERT INTO post_drafts (post_id, mode, body_html, sanitizer_version, saved_at) "
                + "SELECT id, 'HTML', '<p>a</p>', sanitizer_version, now() FROM posts").update();
        db.sql("ANALYZE").update();
        List<Long> failed = db.sql("SELECT id FROM posts WHERE sanitizer_version = 0").query(Long.class).list();
        assertThat(failed).hasSize(5000);

        for (int turn = 0; turn < 3; turn++) {
            long started = System.nanoTime();
            assertThat(stale.published(sanitizer.version(), failed, 100)).isEmpty();
            long published = System.nanoTime() - started;
            assertThat(stale.drafts(sanitizer.version(), failed, 100)).isEmpty();
            long drafts = System.nanoTime() - started - published;
            System.out.printf("skip=5000 posts=10000 published=%.1fms drafts=%.1fms%n", published / 1e6, drafts / 1e6);
            assertThat(published + drafts).isLessThan(2_000_000_000L);
        }
    }

    private Map<String, Object> row(long id) {
        return db.sql("SELECT body_html, sanitizer_version, body_search, summary, version, updated_at::text, "
                + "edited_at::text FROM posts WHERE id = :id").param("id", id).query().singleRow();
    }

    @Test
    void publishedBodiesAndDraftsAreRewrittenWithoutTouchingTheRest() throws Exception {
        long blog = blog();
        long old = post(blog, OLD + "<img src=\"/i/" + KEY + "\">", 0);
        long current = post(blog, "<p onclick=x()>그대로</p>", sanitizer.version());
        draft(current, OLD, 0);
        Map<String, Object> before = row(old);

        assertThat(job.run()).isEqualTo(2);

        Map<String, Object> after = row(old);
        assertThat(after.get("body_html")).isEqualTo("<p>옛 글</p><img src=\"/i/" + KEY + "\">");
        assertThat(after.get("sanitizer_version")).isEqualTo(sanitizer.version());
        assertThat(after.get("body_search")).isEqualTo("옛 글");
        assertThat(after.get("summary")).isEqualTo("옛 글");
        for (String untouched : new String[] {"version", "updated_at", "edited_at"}) {
            assertThat(after.get(untouched)).as(untouched).isEqualTo(before.get(untouched));
        }
        assertThat(row(current).get("body_html")).isEqualTo("<p onclick=x()>그대로</p>");
        assertThat(db.sql("SELECT body_html FROM post_drafts").query(String.class).single()).isEqualTo("<p>옛 글</p>");
        assertThat(job.run()).isZero();
    }

    /** 배경 작업이 읽고 정화한 뒤, 잠그기 전에 사용자가 저장하면 사용자의 내용이 남는다. */
    @Test
    void aSaveMadeWhileTheJobWasWorkingIsKept() throws Exception {
        long blog = blog();
        long published = post(blog, OLD, 0);
        long drafted = post(blog, "<p>x</p>", sanitizer.version());
        draft(drafted, OLD, 0);
        try (var threads = Executors.newSingleThreadExecutor(); Connection user = connection();
                Statement save = user.createStatement()) {
            user.setAutoCommit(false);
            save.execute("SELECT 1 FROM blogs WHERE id = " + blog + " FOR UPDATE");
            Future<Integer> run = threads.submit(job::run);
            waitUntilBlocked();
            save.execute("UPDATE posts SET body_html = '<p>새로 저장</p>', sanitizer_version = " + sanitizer.version()
                    + " WHERE id = " + published);
            save.execute("UPDATE post_drafts SET body_html = '<p>새 임시저장</p>', sanitizer_version = "
                    + sanitizer.version() + " WHERE post_id = " + drafted);
            user.commit();

            // 임시저장 목록은 발행본을 처리한 뒤에 읽으므로 이미 새 버전이다.
            assertThat(run.get()).isZero();
        }
        assertThat(row(published).get("body_html")).isEqualTo("<p>새로 저장</p>");
        assertThat(db.sql("SELECT body_html FROM post_drafts").query(String.class).single())
                .isEqualTo("<p>새 임시저장</p>");
    }

    /** 임시저장도 읽은 뒤에 바뀌면 덮지 않는다. */
    @Test
    void aDraftSavedWhileTheJobWasWorkingIsKept() throws Exception {
        long blog = blog();
        long drafted = post(blog, "<p>x</p>", sanitizer.version());
        draft(drafted, OLD, 0);
        try (var threads = Executors.newSingleThreadExecutor(); Connection user = connection();
                Statement save = user.createStatement()) {
            user.setAutoCommit(false);
            save.execute("SELECT 1 FROM blogs WHERE id = " + blog + " FOR UPDATE");
            Future<Integer> run = threads.submit(job::run);
            waitUntilBlocked();
            save.execute("UPDATE post_drafts SET body_html = '<p>새 임시저장</p>' WHERE post_id = " + drafted);
            user.commit();
            assertThat(run.get()).isZero();
        }
        assertThat(db.sql("SELECT body_html FROM post_drafts").query(String.class).single())
                .isEqualTo("<p>새 임시저장</p>");
    }

    private void waitUntilBlocked() throws Exception {
        for (int i = 0; i < 200; i++) {
            try (Connection watcher = connection(); Statement query = watcher.createStatement();
                    ResultSet found = query.executeQuery(
                            "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock'")) {
                found.next();
                if (found.getInt(1) > 0) {
                    return;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("job never waited for the lock");
    }

    /** 실패하는 글이 나머지를 막지 않고, 알림은 한 번만 남으며 본문은 로그에 없다. */
    @Test
    void aBodyThatCannotBeSanitizedBlocksNothing(CapturedOutput output) throws Exception {
        long blog = blog();
        // rel이 붙으면 512,000바이트를 넘는 옛 본문
        String link = "<a href=\"https://secret.example\">x</a>";
        String tooLong = link.repeat(512_000 / link.length());
        long failing = post(blog, tooLong, 0);
        for (int i = 0; i < 150; i++) {
            post(blog, OLD, 0);
        }

        assertThat(job.run()).isEqualTo(99);
        assertThat(job.run()).isEqualTo(51);
        assertThat(job.run()).isZero();
        assertThat(shown.of(new StoredBody(failing, tooLong, 0))).isEmpty();

        assertThat(row(failing).get("body_html")).isEqualTo(tooLong);
        assertThat(output.getOut().split("stored body could not be sanitized again", -1)).hasSize(2);
        assertThat(output.getOut()).doesNotContain("secret.example", "alert(1)");
    }

    /** E4. 저장한 버전이 낮으면 첫 조회부터 새 규칙이 적용되고, 실패하면 원본이 나가지 않는다. */
    @Test
    void oldBodiesAreSanitizedWhenShown() {
        assertThat(shown.of(new StoredBody(1, OLD, 0))).map(SanitizedBody::html).contains("<p>옛 글</p>");
        assertThat(shown.of(new StoredBody(1, OLD, sanitizer.version() + 1))).map(SanitizedBody::html).contains("<p>옛 글</p>");
        assertThat(shown.of(new StoredBody(1, "<p>지금</p>", sanitizer.version()))).map(SanitizedBody::html).contains("<p>지금</p>");
        assertThat(shown.of(new StoredBody(2, "<p>" + "a".repeat(600_000) + "</p>", 0))).isEqualTo(Optional.empty());
    }

    /** A4 */
    @Test
    void theSanitizerRefusesToRunInsideATransaction() {
        assertThatThrownBy(() -> transaction.execute(status -> sanitizer.sanitize("<p>a</p>", Set.of())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.execute(status -> shown.of(new StoredBody(1, OLD, 0))))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.execute(status -> sanitizer.imageKeys("")))
                .isInstanceOf(IllegalStateException.class);
    }
}
