package com.logline.global.exception;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.AppTest;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import testsupport.ProbeControllers;

/** E19. DB를 일시 정지하거나 끄면 4초 안에 503, 되살리면 앱을 재시작하지 않고 200. */
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ProbeControllers.class)
class DatabaseOutageTest {

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    private static final int DB_PORT = freePort();

    // 껐다 켜도 앱이 같은 주소로 다시 접속하도록 호스트 포트를 고정한다.
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7")
            .withStartupAttempts(5)
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    com.github.dockerjava.api.model.PortBinding.parse("127.0.0.1:" + DB_PORT + ":5432")));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (String setting : AppTest.EXTERNAL_SETTINGS) {
            String[] pair = setting.split("=", 2);
            registry.add(pair[0], () -> pair[1]);
        }
        registry.add("spring.datasource.url",
                () -> "jdbc:postgresql://127.0.0.1:" + DB_PORT + "/" + POSTGRES.getDatabaseName());
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @LocalServerPort
    int port;

    @Test
    void pausedDatabaseAnswers503WithinFourSecondsAndRecovers() throws Exception {
        assertThat(AppTest.get(port, "/test/db").statusCode()).isEqualTo(200);
        var docker = POSTGRES.getDockerClient();

        docker.pauseContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            assertUnavailable("pause, 1건");
            assertAllUnavailable("pause, 동시 30건", 30);
        } finally {
            docker.unpauseContainerCmd(POSTGRES.getContainerId()).exec();
        }
        assertRecovers("unpause");
    }

    @Test
    void stoppedDatabaseAnswers503WithinFourSecondsAndRecovers() throws Exception {
        assertThat(AppTest.get(port, "/test/db").statusCode()).isEqualTo(200);
        var docker = POSTGRES.getDockerClient();

        docker.stopContainerCmd(POSTGRES.getContainerId()).exec();
        try {
            assertUnavailable("stop, 1건");
            assertAllUnavailable("stop, 동시 30건", 30);
        } finally {
            startAgain();
        }
        assertRecovers("start");
    }

    /** Windows의 Docker Desktop은 127.0.0.1 포트 연결에 가끔 실패하므로 시작 요청만 다시 보낸다. */
    private static void startAgain() throws InterruptedException {
        for (int attempt = 1; ; attempt++) {
            try {
                POSTGRES.getDockerClient().startContainerCmd(POSTGRES.getContainerId()).exec();
                return;
            } catch (com.github.dockerjava.api.exception.InternalServerErrorException e) {
                if (attempt == 10 || !e.getMessage().contains("ports are not available")) {
                    throw e;
                }
                System.out.println("E19 컨테이너 시작 재시도 " + attempt);
                Thread.sleep(500);
            }
        }
    }

    private void assertUnavailable(String label) throws Exception {
        long started = System.nanoTime();
        HttpResponse<String> response = AppTest.get(port, "/test/db");
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;
        System.out.println("E19 " + label + ": " + response.statusCode() + " " + elapsedMs + "ms");

        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(elapsedMs).isLessThan(4_000);
        assertThat(response.headers().firstValue("Retry-After")).contains("30");
        assertThat(response.body()).contains("SERVICE_UNAVAILABLE", "잠시 점검 중이에요.");
        // /api/ 주소는 같은 장애를 예시 파일과 같은 JSON으로 답한다.
        HttpResponse<String> api = AppTest.get(port, "/api/test/db");
        ApiErrorTest.matchesContract(503, api);
        assertThat(api.headers().firstValue("Retry-After")).contains("30");
    }

    private void assertAllUnavailable(String label, int count) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(count);
        List<Future<long[]>> results = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                results.add(executor.submit(() -> {
                    barrier.await();
                    long started = System.nanoTime();
                    int status = AppTest.get(port, "/test/db").statusCode();
                    return new long[] {status, (System.nanoTime() - started) / 1_000_000};
                }));
            }
        }
        long slowest = 0;
        for (Future<long[]> result : results) {
            assertThat(result.get()[0]).isEqualTo(503);
            slowest = Math.max(slowest, result.get()[1]);
        }
        System.out.println("E19 " + label + ": 503 x " + count + ", 가장 느린 응답 " + slowest + "ms");
        assertThat(slowest).isLessThan(4_000);
    }

    private void assertRecovers(String label) throws Exception {
        long started = System.nanoTime();
        int status = 0;
        while (System.nanoTime() - started < 30_000_000_000L) {
            status = AppTest.get(port, "/test/db").statusCode();
            if (status == 200) {
                break;
            }
            Thread.sleep(200);
        }
        System.out.println("E19 " + label + " 뒤: " + status + " "
                + (System.nanoTime() - started) / 1_000_000 + "ms");
        assertThat(status).isEqualTo(200);
    }

    /** 컨테이너가 꺼진 동안 다른 접속이 가져가지 않도록 임시 포트 범위(49152 이상) 밖에서 고른다. */
    private static int freePort() {
        for (int attempt = 0; attempt < 100; attempt++) {
            int port = ThreadLocalRandom.current().nextInt(20_000, 40_000);
            try (ServerSocket socket = new ServerSocket(port)) {
                return port;
            } catch (IOException e) {
                // 사용 중이면 다른 번호를 고른다.
            }
        }
        throw new IllegalStateException("빈 포트를 찾지 못했습니다.");
    }
}
