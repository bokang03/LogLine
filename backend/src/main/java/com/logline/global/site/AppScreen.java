package com.logline.global.site;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.util.HtmlUtils;

/**
 * React 화면 파일(index.html과 /assets/app/)의 위치와 버전. 운영은 시작할 때 한 번 읽고 없으면 시작하지
 * 않는다. 개발(logline.screen.reload)은 다시 묶을 때마다 바뀌므로 요청마다 읽고, 잠깐 없어도 된다.
 */
@Configuration(proxyBeanMethods = false)
public class AppScreen implements WebMvcConfigurer {

    public static final String VERSION_HEADER = "X-App-Version";

    /** html은 보낼 내용, version은 배포 파일에 든 index.html의 해시 앞 12자(설계 3.1). */
    public record Index(String html, String version) {
    }

    private final String location;
    private final Resource file;
    private final String contact;
    private final String blogUrl;
    private final Index fixed;

    AppScreen(
            @Value("${logline.screen.location}") String location,
            @Value("${logline.screen.reload:false}") boolean reload,
            @Value("${logline.contact}") String contact,
            SiteAddresses addresses) {
        // 상대 file: 경로는 절대 경로로 바꾼다. 폴더가 아직 없어도 끝의 /를 지킨다.
        this.location = location.startsWith("file:")
                ? Path.of(location.substring(5)).toAbsolutePath().toUri().toString().replaceFirst("/?$", "/")
                : location;
        this.file = new DefaultResourceLoader().getResource(this.location + "index.html");
        this.contact = contact;
        this.blogUrl = addresses.blogOrigin();
        this.fixed = reload ? null : read().orElseThrow(() -> new IllegalStateException(
                "화면 파일이 없어 시작할 수 없습니다: " + location + "index.html"));
    }

    public Optional<Index> index() {
        return fixed != null ? Optional.of(fixed) : read();
    }

    private Optional<Index> read() {
        try (InputStream in = file.getInputStream()) {
            byte[] bytes = in.readAllBytes();
            if (bytes.length == 0) {
                return Optional.empty();
            }
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            String version = HexFormat.of().formatHex(hash, 0, 6);
            // 설정값과 버전은 보낼 때 넣는다. 버전의 해시는 넣기 전의 파일로 계산한다(설계 4.6).
            String html = new String(bytes, StandardCharsets.UTF_8)
                    .replace("__LOGLINE_VERSION__", version)
                    .replace("__LOGLINE_BLOG_URL__", HtmlUtils.htmlEscape(blogUrl, "UTF-8"))
                    .replace("__LOGLINE_CONTACT__", HtmlUtils.htmlEscape(contact, "UTF-8"));
            return Optional.of(new Index(html, version));
        } catch (IOException missing) {
            return Optional.empty();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Vite 파일은 이름에 해시가 있어 그대로 1년 캐시한다. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/app/**")
                .addResourceLocations(location + "assets/app/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)));
    }
}
