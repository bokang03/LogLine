package testsupport;

import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

/** 테스트에만 있는 주소. com.logline 밖에 두어 컴포넌트 검색에 걸리지 않게 한다. */
@TestConfiguration(proxyBeanMethods = false)
@Import(ProbeControllers.Probe.class)
public class ProbeControllers {

    public static final String SECRET = "jdbc:postgresql://10.1.2.3:5432/internal";
    public static final String DUPLICATE_MARK = "SOCIAL-ID-MARK-single";
    public static final String BATCH_MARK = "SOCIAL-ID-MARK-batch";

    @RestController
    public static class Probe {

        private final JdbcClient jdbc;
        private final JdbcTemplate template;
        private final TransactionTemplate transaction;

        Probe(JdbcClient jdbc, JdbcTemplate template, PlatformTransactionManager transactions) {
            this.transaction = new TransactionTemplate(transactions);
            this.jdbc = jdbc;
            this.template = template;
        }

        @GetMapping("/test/db")
        String database() throws DataAccessException {
            return jdbc.sql("SELECT 'ok'").query(String.class).single();
        }

        @GetMapping("/test/slow")
        String slow() {
            return jdbc.sql("SELECT pg_sleep(8)::text").query(String.class).single();
        }

        /** 같은 소셜 식별자를 두 번 넣어 유니크 위반을 낸다. 식별자는 로그에 남으면 안 된다. */
        @GetMapping("/test/duplicate")
        String duplicate() {
            for (int i = 0; i < 2; i++) {
                jdbc.sql("INSERT INTO users (social_provider, social_id, nickname) VALUES ('LOCAL', :id, 'tester')")
                        .param("id", DUPLICATE_MARK)
                        .update();
            }
            return "unreachable";
        }

        /** 일괄 실행의 오류 메시지에는 SQL 인자가 붙을 수 있어 따로 확인한다. */
        @GetMapping("/test/duplicate-batch")
        String duplicateBatch() {
            Object[] row = {BATCH_MARK};
            template.batchUpdate(
                    "INSERT INTO users (social_provider, social_id, nickname) VALUES ('LOCAL', ?, 'tester')",
                    java.util.List.of(row, row));
            return "unreachable";
        }

        /** 쓰기 뒤 자기 연결을 끊고 커밋한다. */
        @GetMapping("/test/commit-lost")
        String commitLost() {
            transaction.executeWithoutResult(status -> {
                jdbc.sql("INSERT INTO users (social_provider, social_id, nickname) VALUES ('LOCAL', 'lost', 'tester')")
                        .update();
                try {
                    jdbc.sql("SELECT pg_terminate_backend(pg_backend_pid())").query(Boolean.class).single();
                } catch (DataAccessException expected) {
                    // 끊긴 것을 모른 채 커밋으로 넘어가는 상황을 만든다.
                }
            });
            return "unreachable";
        }

        /** 지연 제약은 커밋할 때 검사한다. 임시 테이블은 롤백과 함께 사라진다. */
        @GetMapping("/test/commit-violation")
        String commitViolation() {
            transaction.executeWithoutResult(status -> {
                template.execute("CREATE TEMP TABLE probe_deferred "
                        + "(v int UNIQUE DEFERRABLE INITIALLY DEFERRED) ON COMMIT DROP");
                template.execute("INSERT INTO probe_deferred VALUES (1), (1)");
            });
            return "unreachable";
        }

        @GetMapping("/test/boom")
        String boom() {
            throw new IllegalStateException("connect failed: " + SECRET);
        }

        @GetMapping("/test/settings")
        @ResponseBody
        Map<String, String> settings() {
            return Map.of(
                    "lock_timeout", show("lock_timeout"),
                    "idle_in_transaction_session_timeout", show("idle_in_transaction_session_timeout"),
                    "statement_timeout", show("statement_timeout"));
        }

        private String show(String name) {
            return jdbc.sql("SELECT current_setting(:name)").param("name", name).query(String.class).single();
        }
    }
}
