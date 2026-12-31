package com.logline.common.config;

import java.net.URI;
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
        REQUIRED.put("logline.contact", "LOGLINE_CONTACT");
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
            if (!isHttps(environment.getProperty("logline.base-url", ""))) {
                throw new IllegalStateException("LOGLINE_BASE_URL은 https 주소여야 합니다.");
            }
        };
    }

    private static boolean isHttps(String value) {
        try {
            URI uri = URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
