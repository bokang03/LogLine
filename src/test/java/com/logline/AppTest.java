package com.logline;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** 테스트 공통 값과 HTTP 요청 도구. */
public final class AppTest {

    public static final String[] EXTERNAL_SETTINGS = {
        "logline.base-url=https://logline.test",
        "logline.contact=test@logline.test",
        "logline.kakao.client-id=test-id",
        "logline.kakao.client-secret=test-secret",
        "logline.google.client-id=test-id",
        "logline.google.client-secret=test-secret"
    };

    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private AppTest() {
    }

    public static HttpResponse<String> get(int port, String path, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
