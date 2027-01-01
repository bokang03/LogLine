package com.logline.common.site;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.regex.Pattern;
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

    private static final Pattern FILE_PATH = Pattern.compile("[A-Za-z0-9_./-]+");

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
        } else {
            served = servesFile(site, request.getRequestURI().substring(request.getContextPath().length()));
        }
        if (!served) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return true;
    }

    /** 정적 파일은 주소별 폴더로 나눈다. 인코딩, ;, 상위 폴더 표시가 든 경로는 받지 않는다. */
    private static boolean servesFile(Site site, String path) {
        String folder = site == Site.BLOG ? "/assets/blog/" : "/assets/app/";
        return path.startsWith(folder) && FILE_PATH.matcher(path).matches() && !path.contains("..");
    }

    private static <A extends java.lang.annotation.Annotation> A find(HandlerMethod method, Class<A> type) {
        A found = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), type);
        return found != null ? found : AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), type);
    }
}
