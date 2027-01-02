package com.logline.domain.reader;

import static com.logline.domain.account.AccountTestBase.POSTGRES;
import static com.logline.AppTest.BLOG_HOST;
import static org.assertj.core.api.Assertions.assertThat;

import com.logline.domain.post.PostTestBase;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.test.web.server.LocalServerPort;

/** 방문자 시험의 바탕. 블로그 주소에는 쿠키 없이 요청한다. */
public abstract class ReaderTestBase extends PostTestBase {

    private static final HttpClient VISITOR = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Pattern SOURCE = Pattern.compile("src=\"(/i/[^\"]*)\"");

    @LocalServerPort
    public int serverPort;

    public HttpResponse<byte[]> visit(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                .timeout(Duration.ofSeconds(60))
                .header("Host", BLOG_HOST);
        if (headers.length > 0) {
            request.headers(headers);
        }
        return VISITOR.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** 다른 IP의 방문자. 루프백의 다른 주소에서 연결한다. */
    public HttpResponse<byte[]> visitFrom(String address, String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().localAddress(java.net.InetAddress.getByName(address)).build()) {
            return client.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + serverPort + path))
                    .timeout(Duration.ofSeconds(60)).header("Host", BLOG_HOST).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
        }
    }

    public int status(String path, String... headers) throws IOException, InterruptedException {
        return visit(path, headers).statusCode();
    }

    public String page(String path) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = visit(path);
        assertThat(response.statusCode()).as(path).isEqualTo(200);
        return text(response);
    }

    public static String text(HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    /** 화면의 본문 이미지 주소. 브라우저가 읽는 것처럼 &amp;amp;를 &amp;로 바꾼다. */
    public static List<String> sources(String page) {
        List<String> found = new ArrayList<>();
        Matcher source = SOURCE.matcher(page);
        while (source.find()) {
            found.add(source.group(1).replace("&amp;", "&"));
        }
        return found;
    }

    public static String token(String shareUrl) {
        return shareUrl.substring(shareUrl.lastIndexOf('/') + 1);
    }

    public void suspendPost(long id, boolean suspended) {
        db.sql("UPDATE posts SET suspended_at = CASE WHEN ? THEN now() END, suspension_reason ="
                + " CASE WHEN ? THEN '시험으로 중단한 글입니다' END WHERE id = ?").params(suspended, suspended, id).update();
    }

    public void suspendBlog(boolean suspended) {
        db.sql("UPDATE blogs SET suspended_at = CASE WHEN ? THEN now() END, suspension_reason ="
                + " CASE WHEN ? THEN '시험으로 중단한 블로그입니다' END").params(suspended, suspended).update();
    }

    static {
        assertThat(POSTGRES.isRunning()).isTrue();
    }
}
