package com.logline.global.config;

import java.net.URI;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** 설계 7.3의 4번. 필수 값이 하나라도 없으면 DB에 접속하기 전에 시작을 중단한다. */
@Configuration(proxyBeanMethods = false)
class RequiredSettingsCheck {

    /** 설정 이름과 환경 변수 이름(.env.example). 메시지에는 환경 변수 이름만 쓰고 값은 쓰지 않는다. */
    private static final Map<String, String> REQUIRED = new LinkedHashMap<>();

    static {
        REQUIRED.put("logline.base-url", "LOGLINE_BASE_URL");
        REQUIRED.put("logline.app-url", "LOGLINE_APP_URL");
        REQUIRED.put("logline.contact", "LOGLINE_CONTACT");
        REQUIRED.put("logline.signing-key", "LOGLINE_SIGNING_KEY");
        REQUIRED.put("logline.s3.endpoint", "LOGLINE_S3_ENDPOINT");
        REQUIRED.put("logline.s3.region", "LOGLINE_S3_REGION");
        REQUIRED.put("logline.s3.bucket", "LOGLINE_S3_BUCKET");
        REQUIRED.put("logline.s3.access-key", "LOGLINE_S3_ACCESS_KEY");
        REQUIRED.put("logline.s3.secret-key", "LOGLINE_S3_SECRET_KEY");
        REQUIRED.put("logline.kakao.client-id", "KAKAO_CLIENT_ID");
        REQUIRED.put("logline.kakao.client-secret", "KAKAO_CLIENT_SECRET");
        REQUIRED.put("logline.google.client-id", "GOOGLE_CLIENT_ID");
        REQUIRED.put("logline.google.client-secret", "GOOGLE_CLIENT_SECRET");
        REQUIRED.put("spring.datasource.url", "LOGLINE_DB_URL");
        REQUIRED.put("spring.datasource.username", "LOGLINE_DB_USERNAME");
        REQUIRED.put("spring.datasource.password", "LOGLINE_DB_PASSWORD");
    }

    @Bean
    static BeanFactoryPostProcessor requiredSettings(Environment environment) {
        return beanFactory -> {
            // 개발 PC에서는 소셜 키 없이 실행하고, DB 접속 정보는 Docker Compose가 넘겨준다.
            if (beanFactory.getBeanNamesForType(DevelopmentEnvironment.class, true, false).length > 0) {
                return;
            }
            List<String> missing = REQUIRED.entrySet().stream()
                    .filter(entry -> environment.getProperty(entry.getKey(), "").isBlank())
                    .map(Map.Entry::getValue)
                    .toList();
            if (!missing.isEmpty()) {
                throw new IllegalStateException("필수 운영 설정이 없습니다: " + String.join(", ", missing));
            }
            requireValidFormats(environment);
        };
    }

    /** 값은 메시지에 넣지 않는다. */
    private static void requireValidFormats(Environment environment) {
        URI blog = siteUrl(environment, "logline.base-url", "LOGLINE_BASE_URL");
        URI app = siteUrl(environment, "logline.app-url", "LOGLINE_APP_URL");
        // 쿠키는 포트를 구분하지 않으므로 포트만 다른 주소는 같은 주소로 본다.
        if (blog.getHost().equalsIgnoreCase(app.getHost())) {
            throw new IllegalStateException("LOGLINE_BASE_URL과 LOGLINE_APP_URL의 호스트가 달라야 합니다.");
        }
        url(environment, "logline.s3.endpoint", "LOGLINE_S3_ENDPOINT", "https", "http");
        byte[] key;
        try {
            key = Base64.getDecoder().decode(environment.getProperty("logline.signing-key", "").strip());
        } catch (IllegalArgumentException e) {
            key = new byte[0];
        }
        if (key.length < 32) {
            throw new IllegalStateException("LOGLINE_SIGNING_KEY는 base64로 적은 32바이트 이상이어야 합니다.");
        }
    }

    /** 두 주소는 스킴, 호스트, 포트만 쓴다. 나머지를 적으면 조용히 버려지므로 거절한다. */
    private static URI siteUrl(Environment environment, String property, String variable) {
        URI uri = url(environment, property, variable, "https");
        boolean originOnly = (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getRawUserInfo() == null;
        // 끝에 점을 붙인 호스트는 브라우저가 보내는 Host와 맞지 않아 모든 요청이 404가 된다.
        if (!originOnly || uri.getHost().endsWith(".")) {
            throw new IllegalStateException(variable + "에는 https://호스트[:포트]만 적어 주세요.");
        }
        return uri;
    }

    private static URI url(Environment environment, String property, String variable, String... schemes) {
        try {
            URI uri = URI.create(environment.getProperty(property, ""));
            if (uri.getHost() != null && Arrays.stream(schemes).anyMatch(s -> s.equalsIgnoreCase(uri.getScheme()))) {
                return uri;
            }
        } catch (IllegalArgumentException e) {
            // 아래에서 같은 메시지로 알린다.
        }
        throw new IllegalStateException(variable + "은 " + schemes[0] + " 주소여야 합니다.");
    }
}