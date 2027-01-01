package com.logline;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** 테스트 공통 값과 HTTP 요청 도구. */
public final class AppTest {

    public static final String BLOG_HOST = "logline.test";
    public static final String APP_HOST = "app.logline.test";

    public static final String[] EXTERNAL_SETTINGS = {
        "logline.base-url=https://" + BLOG_HOST,
        "logline.app-url=https://" + APP_HOST,
        "logline.contact=test@logline.test",
        // 32바이트를 base64로 적은 시험용 값
        "logline.signing-key=dGVzdC1vbmx5LXNpZ25pbmcta2V5LTMyLWJ5dGVzISE=",
        "logline.s3.endpoint=https://storage.logline.test",
        "logline.s3.region=test-region",
        "logline.s3.bucket=test-bucket",
        "logline.s3.access-key=test-access",
        "logline.s3.secret-key=test-secret",
        "logline.kakao.client-id=test-id",
        "logline.kakao.client-secret=test-secret",
        "logline.google.client-id=test-id",
        "logline.google.client-secret=test-secret"
    };

    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private AppTest() {
    }

    /** 작업 주소로 요청한다. */
    public static HttpResponse<String> get(int port, String path, String... headers)
            throws IOException, InterruptedException {
        return send(port, "GET", APP_HOST, path, headers);
    }

    /** 블로그 주소로 요청한다. */
    public static HttpResponse<String> blog(int port, String path, String... headers)
            throws IOException, InterruptedException {
        return send(port, "GET", BLOG_HOST, path, headers);
    }

    public static HttpResponse<String> send(int port, String method, String host, String path, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .header("Host", host);
        if (headers.length > 0) {
            request.headers(headers);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
