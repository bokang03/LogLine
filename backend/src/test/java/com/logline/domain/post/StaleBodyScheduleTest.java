package com.logline.domain.post;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.domain.account.AccountTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 배경 작업은 서버가 켜진 동안 스스로 돈다. */
@TestPropertySource(properties = "logline.post.resanitize-interval=200ms")
class StaleBodyScheduleTest extends AccountTestBase {

    @Test
    void oldDraftsAreRewrittenByThemselves() throws Exception {
        member("subject-1", "writer");
        long id = db.sql("INSERT INTO posts (blog_id, client_key) SELECT id, :key FROM blogs RETURNING id")
                .param("key", UUID.randomUUID()).query(Long.class).single();
        db.sql("INSERT INTO post_drafts (post_id, mode, body_html, sanitizer_version) "
                + "VALUES (:id, 'RICH', '<p id=a>b</p>', 0)").param("id", id).update();

        String body = "";
        for (int i = 0; i < 100 && !body.equals("<p>b</p>"); i++) {
            Thread.sleep(100);
            body = db.sql("SELECT body_html FROM post_drafts").query(String.class).single();
        }
        assertThat(body).isEqualTo("<p>b</p>");
    }
}
