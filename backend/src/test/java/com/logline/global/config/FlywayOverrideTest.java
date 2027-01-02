package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.logline.AppTest;
import com.logline.LogLineApplication;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 스키마 변경 전용 접속 설정이 있으면 시작하지 않고, 앱 DB를 건드리지 않는다. */
@ExtendWith(OutputCaptureExtension.class)
class FlywayOverrideTest {

    private static final String MARK = "SECRET-MARK-flyway";

    @Test
    void separateFlywayConnectionStopsStartupWithoutTouchingTheDatabase(CapturedOutput output) throws Exception {
        try (PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18.7")) {
            postgres.start();
            for (String setting : List.of(
                    "spring.flyway.url=jdbc:postgresql://127.0.0.1:1/" + MARK,
                    "spring.flyway.user=" + MARK,
                    "spring.flyway.password=" + MARK)) {
                String name = setting.substring(0, setting.indexOf('='));

                assertThatThrownBy(() -> start(postgres, setting))
                        .hasStackTraceContaining("지원하지 않는 설정입니다: " + name)
                        .satisfies(e -> assertThat(stackTrace(e)).doesNotContain(MARK));
                assertThat(hasHistoryTable(postgres)).as(name).isFalse();
            }
            assertThat(output.getAll()).doesNotContain(MARK);

            // 전용 설정이 없으면 같은 DB에 적용된다. 주소 끝의 "/"는 허용한다.
            start(postgres, "logline.base-url=https://" + AppTest.BLOG_HOST + "/");
            assertThat(hasHistoryTable(postgres)).isTrue();
        }
    }

    private static void start(PostgreSQLContainer postgres, String extra) {
        String overridden = extra.substring(0, extra.indexOf('=') + 1);
        List<String> arguments = new ArrayList<>();
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            if (!setting.startsWith(overridden)) {
                arguments.add("--" + setting);
            }
        }
        arguments.add("--" + extra);
        arguments.add("--server.port=0");
        arguments.add("--spring.datasource.url=" + postgres.getJdbcUrl());
        arguments.add("--spring.datasource.username=" + postgres.getUsername());
        arguments.add("--spring.datasource.password=" + postgres.getPassword());
        SpringApplication.run(LogLineApplication.class, arguments.toArray(String[]::new)).close();
    }

    private static boolean hasHistoryTable(PostgreSQLContainer postgres) throws Exception {
        try (Connection connection = DriverManager.getConnection(
                        postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
                ResultSet result = connection.createStatement()
                        .executeQuery("SELECT to_regclass('public.flyway_schema_history') IS NOT NULL")) {
            result.next();
            return result.getBoolean(1);
        }
    }

    private static String stackTrace(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
