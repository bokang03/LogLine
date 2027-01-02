package com.logline.global.exception;

import org.springframework.context.annotation.Configuration;
import org.thymeleaf.spring6.view.ThymeleafViewResolver;

/**
 * 화면은 경로의 확장자와 상관없이 HTML이다. 그대로 두면 Thymeleaf가 /assets/app/nothing.js의 404 화면에
 * application/javascript를 붙인다(리뷰 3의 2.3).
 */
@Configuration(proxyBeanMethods = false)
class ErrorViews {

    ErrorViews(ThymeleafViewResolver resolver) {
        resolver.setContentType("text/html;charset=UTF-8");
        resolver.setForceContentType(true);
    }
}
