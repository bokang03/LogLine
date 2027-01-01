package com.logline.common.security;

import com.logline.common.site.Site;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 설계 3.1의 권한. 없는 주소는 여기까지 오지 않으므로 로그인과 상관없이 404다. */
@Configuration(proxyBeanMethods = false)
class AccessInterceptor implements HandlerInterceptor, WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 주소 확인(SiteInterceptor, 순서 0) 뒤에 본다.
        registry.addInterceptor(this).order(10);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method) || request.getDispatcherType() == DispatcherType.ERROR
                || !Site.isApi(request)) {
            return true;
        }
        Access access = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), Access.class);
        if (access == null) {
            access = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), Access.class);
        }
        Access.Level level = access == null ? Access.Level.MEMBER : access.value();
        SessionUser user = SessionUser.current();
        boolean allowed = switch (level) {
            case PUBLIC -> true;
            case SIGNED_IN -> user != null;
            case MEMBER -> user != null && user.isMember();
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return true;
    }
}
