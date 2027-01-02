package com.logline.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;

class MigrationConnectionTest {

    /**
     * Docker Compose로 켜면(bootRun) Spring Boot는 Flyway에 풀이 아닌 SimpleDriverDataSource를 넘긴다.
     * 접속 정보와 제한 시간은 애플리케이션의 연결 풀에서 가져와야 한다.
     */
    @Test
    void usesThePoolSettingsEvenWhenFlywayReceivesAnotherDataSource() {
        try (HikariDataSource pool = new HikariDataSource()) {
            pool.setJdbcUrl("jdbc:postgresql://127.0.0.1:1/logline");
            pool.setUsername("user");
            pool.setPassword("password");
            pool.addDataSourceProperty("options", "-c lock_timeout=2s");
            FluentConfiguration configuration = new FluentConfiguration();
            configuration.dataSource(new SimpleDriverDataSource());

            new MigrationConnection()
                    .migrationConnectionWithoutQueryLimit(pool, new FlywayProperties())
                    .customize(configuration);

            DriverManagerDataSource migration = (DriverManagerDataSource) configuration.getDataSource();
            assertThat(migration.getUrl()).isEqualTo(pool.getJdbcUrl());
            assertThat(migration.getUsername()).isEqualTo("user");
            assertThat(migration.getConnectionProperties().getProperty("options"))
                    .isEqualTo("-c lock_timeout=2s -c statement_timeout=600s");
        }
    }
}
