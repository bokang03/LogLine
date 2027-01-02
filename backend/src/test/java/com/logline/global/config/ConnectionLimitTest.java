package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.AppTest;
import com.zaxxer.hikari.HikariDataSource;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.ProbeControllers;

/** PostgreSQL의 연결 수(53300)를 다 쓴 상태에서 새 연결이 필요한 요청은 503이다. */
// 남는 연결이 없어야 새 연결이 필요해지므로, 이 시험에서만 유휴 연결을 채우지 않는다.
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.datasource.hikari.minimum-idle=0")
@Import(ProbeControllers.class)
@ExtendWith(OutputCaptureExtension.class)
class ConnectionLimitTest {

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:18.7").withCommand("postgres", "-c", "max_connections=12");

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

    @LocalServerPort
    int port;

    @Autowired
    DataSource dataSource;

    @Test
    void exhaustedDatabaseConnectionsAnswer503(CapturedOutput output) throws Exception {
        assertThat(AppTest.get(port, "/test/db").statusCode()).isEqualTo(200);
        var pool = dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
        List<Connection> others = new ArrayList<>();
        try {
            fill(others);
            pool.softEvictConnections();
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (pool.getTotalConnections() > 0 && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertThat(pool.getTotalConnections()).isZero();
            Thread.sleep(500);
            // 풀이 내놓은 자리까지 채운다.
            assertThat(fill(others)).isEqualTo("53300");

            HttpResponse<String> response = AppTest.get(port, "/test/db");

            System.out.println("connection limit: " + response.statusCode());
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.headers().firstValue("Retry-After")).contains("30");
            assertThat(output.getAll()).contains("db_connection_failed");
        } finally {
            for (Connection connection : others) {
                connection.close();
            }
        }
    }

    /** 거절될 때까지 연결을 열고, 거절한 SQLSTATE를 돌려준다. */
    private static String fill(List<Connection> connections) {
        for (int i = 0; i < 50; i++) {
            try {
                connections.add(DriverManager.getConnection(
                        POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
            } catch (SQLException e) {
                return e.getSQLState();
            }
        }
        throw new AssertionError("연결 제한에 닿지 않았습니다.");
    }
}
