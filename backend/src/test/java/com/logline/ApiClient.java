package com.logline;

import static com.logline.AppTest.APP_HOST;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 작업 주소의 브라우저 흉내. 쿠키를 기억하고 변경 요청에는 Origin과 CSRF 토큰을 붙인다. */
public final class ApiClient {

    public static final String ORIGIN = "https://" + APP_HOST;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final int port;
    private final Map<String, String> cookies = new ConcurrentHashMap<>();

    public ApiClient(int port) {
        this.port = port;
    }

    /** 같은 세션을 가진 다른 창. */
    public ApiClient copy() {
        ApiClient other = new ApiClient(port);
        other.cookies.putAll(cookies);
        return other;
    }

    public HttpResponse<String> get(String path, String... headers) throws IOException, InterruptedException {
        return send("GET", path, null, headers);
    }

    /** 헤더를 준 것만 붙인다. */
    public HttpResponse<String> send(String method, String path, String body, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body))
                .header("Host", APP_HOST);
        if (headers.length > 0) {
            request.headers(headers);
        }
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream()
                    .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                    .reduce((a, b) -> a + "; " + b).orElseThrow());
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        for (String cookie : response.headers().allValues("Set-Cookie")) {
            String[] pair = cookie.split(";", 2)[0].split("=", 2);
            cookies.put(pair[0], pair[1]);
        }
        return response;
    }

    /** 토큰을 받아 변경 요청을 보낸다. */
    public HttpResponse<String> write(String method, String path, String json)
            throws IOException, InterruptedException {
        return send(method, path, json, "Origin", ORIGIN, "X-CSRF-TOKEN", token(),
                "Content-Type", "application/json");
    }

    public JsonNode session() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/session");
        if (response.statusCode() != 200) {
            throw new AssertionError("GET /api/session " + response.statusCode() + " " + response.body());
        }
        return json(response);
    }

    public String token() throws IOException, InterruptedException {
        return session().get("csrfToken").asString();
    }

    public String cookie() {
        return cookies.get("__Host-SESSION");
    }

    public void cookie(String value) {
        cookies.put("__Host-SESSION", value);
    }

    public static JsonNode json(HttpResponse<String> response) {
        return JSON.readTree(response.body());
    }
}
