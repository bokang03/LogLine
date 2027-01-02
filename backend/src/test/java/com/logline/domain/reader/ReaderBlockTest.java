package com.logline.domain.reader;

import static org.assertj.core.api.Assertions.assertThat;

import com.logline.ApiClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 설계 6.3: 같은 주소에서 1분에 404가 60회를 넘으면 10분 동안 /p/, /i/, /preview/가 평소의 404다. */
@ExtendWith(OutputCaptureExtension.class)
class ReaderBlockTest extends ReaderTestBase {

    @Test
    void tooManyMissesHideTheTokenAddressesForTenMinutes(CapturedOutput output) throws Exception {
        ApiClient owner = member("s1", "writer");
        String key = upload(owner);
        Map<String, Object> content = content("글", "<p>a</p>" + img(key));
        long shared = create(owner, content);
        String token = token(publish(owner, shared, 1, "UNLISTED", content).get("share").get("url").asString());
        long open = create(owner, content);
        publish(owner, open, 1, "PUBLIC", content);

        // 남의 사이트가 없는 주소를 이미지로 잔뜩 넣은 화면. 그 방문자는 막히지 않는다.
        for (int i = 0; i < 61; i++) {
            assertThat(status("/i/AAAAAAAAAAAAAAAAAAAAAA", "Sec-Fetch-Site", "cross-site")).isEqualTo(404);
            assertThat(status("/p/AAAAAAAAAAAAAAAAAAAAAA", "Sec-Fetch-Site", "cross-site")).isEqualTo(404);
            assertThat(status("/preview/x", "Sec-Fetch-Site", "cross-site")).isEqualTo(404);
            assertThat(status("/i/AAAAAAAAAAAAAAAAAAAAAA")).isEqualTo(404);
        }
        assertThat(status("/p/" + token)).isEqualTo(200);
        assertThat(status("/i/" + key)).isEqualTo(200);

        List<String> paths = List.of("/p/AAAAAAAAAAAAAAAAAAAAAA", "/preview/x", "/t/AAAAAAAAAAAAAAAAAAAAAA");
        List<String> usual = new java.util.ArrayList<>();
        for (String path : paths) {
            usual.add(comparable(visit(path)));
        }
        // 위의 3번까지 합쳐 60번
        for (int i = 0; i < 57; i++) {
            assertThat(status("/p/AAAAAAAAAAAAAAAAAAAAAA")).isEqualTo(404);
        }
        assertThat(status("/p/" + token)).as("60회까지는 막지 않는다").isEqualTo(200);
        assertThat(status("/p/AAAAAAAAAAAAAAAAAAAAAA")).isEqualTo(404);

        for (int i = 0; i < paths.size(); i++) {
            assertThat(comparable(visit(paths.get(i)))).as(paths.get(i)).isEqualTo(usual.get(i));
        }
        var blocked = visit("/p/" + token);
        assertThat(blocked.statusCode()).isEqualTo(404);
        assertThat(blocked.headers().firstValue("Retry-After")).isEmpty();
        assertThat(text(blocked)).contains("NOT_FOUND");
        // 이미지는 차단 대상이 아니다.
        assertThat(status("/i/" + key)).isEqualTo(200);
        assertThat(List.of(status("/@writer"), status("/@writer/posts/" + open))).containsOnly(200);
        assertThat(output.getAll()).contains("address_blocked_for_misses").doesNotContain(token);

        advance(Duration.ofMinutes(9));
        assertThat(status("/p/" + token)).isEqualTo(404);
        advance(Duration.ofMinutes(1).plusSeconds(1));
        assertThat(status("/p/" + token)).isEqualTo(200);
        assertThat(status("/i/" + key)).isEqualTo(200);
    }

    /** 상태, 모든 헤더, 본문. 추적 ID와 날짜만 뺀다. */
    private static String comparable(java.net.http.HttpResponse<byte[]> response) {
        Map<String, List<String>> headers = new java.util.TreeMap<>(response.headers().map());
        headers.remove("x-trace-id");
        headers.remove("date");
        return response.statusCode() + " " + headers + " "
                + text(response).replaceAll("[0-9a-f]{8}-[0-9a-f-]{27}", "TRACE");
    }
}
