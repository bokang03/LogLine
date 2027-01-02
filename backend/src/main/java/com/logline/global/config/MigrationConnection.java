package com.logline.global.config;

import com.zaxxer.hikari.HikariDataSource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.util.StringUtils;

/**
 * Flyway는 연결 풀을 쓰지 않고 따로 접속한다. 오래 걸리는 스키마 변경이 끊기지 않도록
 * statement_timeout과 socketTimeout만 600초로 늘리고, lock_timeout 등 나머지 설정은 그대로 둔다.
 * 제한을 아예 없애면 DB가 멈췄을 때 시작이 끝나지 않아 재시작도 일어나지 않는다.
 * 풀의 연결에 SET을 실행하면 그 연결이 화면 요청에 다시 쓰이므로 연결 자체를 나눈다.
 */
@Configuration(proxyBeanMethods = false)
class MigrationConnection {

    @Bean
    FlywayConfigurationCustomizer migrationConnectionWithoutQueryLimit(DataSource dataSource, FlywayProperties flyway) {
        // configuration.getDataSource()는 Docker Compose로 켜면 풀이 아니므로 애플리케이션의 풀을 직접 받는다.
        return configuration -> {
            rejectSeparateConnection(flyway);
            if (!(dataSource instanceof HikariDataSource pool)) {
                throw new IllegalStateException("Flyway 연결 설정을 만들 수 없는 DataSource입니다.");
            }
            Properties properties = new Properties();
            properties.putAll(pool.getDataSourceProperties());
            properties.setProperty("socketTimeout", "600");
            properties.setProperty("connectTimeout", "3");
            // 같은 항목은 뒤에 적은 값이 적용된다.
            properties.setProperty("options",
                    properties.getProperty("options", "") + " -c statement_timeout=600s");

            DriverManagerDataSource migration =
                    new DriverManagerDataSource(pool.getJdbcUrl(), pool.getUsername(), pool.getPassword());
            migration.setConnectionProperties(properties);
            configuration.dataSource(migration);
        };
    }

    /**
     * 스키마 변경 전용 접속은 지원하지 않는다. 조용히 무시하면 지정한 곳이 아닌 DB에 적용되므로
     * 시작을 멈춘다. 값은 메시지에 넣지 않는다.
     */
    private static void rejectSeparateConnection(FlywayProperties flyway) {
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("spring.flyway.url", flyway.getUrl());
        settings.put("spring.flyway.user", flyway.getUser());
        settings.put("spring.flyway.password", flyway.getPassword());
        List<String> present = settings.entrySet().stream()
                .filter(entry -> StringUtils.hasText(entry.getValue()))
                .map(Map.Entry::getKey)
                .toList();
        if (!present.isEmpty()) {
            throw new IllegalStateException("지원하지 않는 설정입니다: " + String.join(", ", present));
        }
    }
}
