package com.logline.common.site;

import com.logline.common.error.JsonErrors;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 다른 쪽 주소의 경로를 열면 404다(설계 1.2의 규칙 3). */
@Configuration(proxyBeanMethods = false)
class SiteInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Site site = Site.of(request);
        boolean served;
        if (handler instanceof HandlerMethod method) {
            OnSite allowed = find(method, OnSite.class);
            served = allowed != null && Arrays.asList(allowed.value()).contains(site);
            if (served && find(method, JsonErrors.class) != null) {
                request.setAttribute(JsonErrors.ATTRIBUTE, true);
            }
        } else {
            served = servesFile(site, request.getRequestURI().substring(request.getContextPath().length()));
        }
        if (!served) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return true;
    }

    /** 정적 파일. 블로그 주소에는 스타일시트만 둔다. */
    private static boolean servesFile(Site site, String path) {
        return site == Site.BLOG
                ? path.startsWith("/css/blog") || path.startsWith("/css/theme-")
                : path.startsWith("/css/app") || path.startsWith("/webjars/");
    }

    private static <A extends java.lang.annotation.Annotation> A find(HandlerMethod method, Class<A> type) {
        A found = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), type);
        return found != null ? found : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), type);
    }
}
