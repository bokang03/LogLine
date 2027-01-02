package com.logline.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import com.logline.AppTest;
import com.logline.FakeProvider;
import com.logline.global.security.LoginStartLimit;
import com.logline.global.security.RateLimiter;
import com.logline.global.security.SocialProviders;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** 로그인과 가입 시험의 바탕. 실제 DB와 가짜 제공자를 쓴다. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(AccountTestBase.Doubles.class)
public abstract class AccountTestBase {

    /** 횟수 제한의 1분 창을 시험마다 새로 시작하려고 시각을 앞으로 옮긴다. */
    public static final AtomicLong CLOCK_OFFSET = new AtomicLong();
    public static final List<HttpSession> SESSIONS = new CopyOnWriteArrayList<>();
    public static final FakeProvider PROVIDER = new FakeProvider();

    // 클래스마다 컨텍스트를 새로 만들지만 컨테이너와 제공자는 JVM이 끝날 때까지 같이 쓴다.
    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Doubles {

        @Bean
        SocialProviders fakeProviders() {
            return PROVIDER.providers();
        }

        @Bean
        @Primary
        RateLimiter testRateLimiter() {
            return new RateLimiter(120, 10_000, testClock());
        }

        @Bean
        @Primary
        LoginStartLimit testLoginStartLimit() {
            return new LoginStartLimit(new RateLimiter(30, 10_000, testClock()));
        }

        private static Clock testClock() {
            return new Clock() {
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
                    return Instant.now().plusMillis(CLOCK_OFFSET.get());
                }
            };
        }

        @Bean
        HttpSessionListener sessions() {
            return new HttpSessionListener() {
                @Override
                public void sessionCreated(HttpSessionEvent event) {
                    SESSIONS.add(event.getSession());
                }

                @Override
                public void sessionDestroyed(HttpSessionEvent event) {
                    SESSIONS.remove(event.getSession());
                }
            };
        }
    }

    @DynamicPropertySource
    public static void properties(DynamicPropertyRegistry registry) {
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            String[] pair = setting.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        }
        registry.add("logline.admin-accounts", () -> "KAKAO:admin-subject");
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    public int port;

    @Autowired
    public JdbcClient db;

    @BeforeEach
    public void emptyDatabase() {
        db.sql("TRUNCATE users, retired_handles CASCADE").update();
        CLOCK_OFFSET.addAndGet(Duration.ofMinutes(2).toMillis());
    }

    /** 로그인을 시작해 제공자로 보낼 때의 값. */
    public record Started(URI location, String state, String nonce) {
    }

    public ApiClient client() {
        return new ApiClient(port);
    }

    public Started start(ApiClient client, String provider) throws IOException, InterruptedException {
        HttpResponse<String> response = client.get("/oauth2/authorization/" + provider);
        assertThat(response.statusCode()).isEqualTo(302);
        URI location = URI.create(response.headers().firstValue("Location").orElseThrow());
        Map<String, String> query = new HashMap<>();
        for (String pair : location.getRawQuery().split("&")) {
            String[] parts = pair.split("=", 2);
            query.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
        }
        return new Started(location, query.get("state"), query.get("nonce"));
    }

    public HttpResponse<String> callback(ApiClient client, String provider, String query)
            throws IOException, InterruptedException {
        return client.get("/login/oauth2/code/" + provider + "?" + query);
    }

    /** 로그인하고 이동한 곳을 돌려준다. */
    public String login(ApiClient client, String subject) throws IOException, InterruptedException {
        Started started = start(client, "kakao");
        HttpResponse<String> response = callback(client, "kakao",
                "code=" + PROVIDER.code(subject, started.nonce()) + "&state=" + started.state());
        assertThat(response.statusCode()).isEqualTo(303);
        return response.headers().firstValue("Location").orElseThrow();
    }

    public static String signupBody(String nickname, String handle) {
        return "{\"nickname\":\"" + nickname + "\",\"handle\":\"" + handle
                + "\",\"blogName\":null,\"terms\":true,\"privacy\":true,\"age14\":true}";
    }

    public ApiClient member(String subject, String handle) throws IOException, InterruptedException {
        ApiClient client = client();
        login(client, subject);
        HttpResponse<String> response = client.write("POST", "/api/signup", signupBody("닉네임", handle));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return client;
    }

    public long count(String table) {
        return db.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }

    public static Connection connection() throws SQLException {
        return DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }
}
