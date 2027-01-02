package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.AppTest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 12초 걸리는 마이그레이션이 있어도 시작하고, 그 뒤 요청용 연결의 제한은 그대로다. */
@DirtiesContext
@SpringBootTest(properties = "spring.flyway.locations=classpath:db/migration,classpath:db/slow")
@ExtendWith(OutputCaptureExtension.class)
class SlowMigrationTest {

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    private static final String PASSWORD = "SECRET-MARK-db-password";

    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:18.7").withPassword(PASSWORD);

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            String[] pair = setting.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        }
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    JdbcClient jdbc;

    @Test
    void migrationLongerThanQueryLimitsSucceeds(CapturedOutput output) {
        assertThat(jdbc.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
                .query(String.class).list()).containsExactly("1", "2", "900");
        assertThat(jdbc.sql("SELECT current_setting('statement_timeout')").query(String.class).single())
                .isEqualTo("5s");
        assertThat(output.getAll()).doesNotContain(PASSWORD);
    }
}
