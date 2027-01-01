package com.logline;

import com.logline.common.security.Access;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** @Access가 붙었는데 /api/ 밖의 주소를 받는 처리기를 찾는다. */
final class AccessRules {

    private AccessRules() {
    }

    static Set<String> handlersOutsideApi(RequestMappingHandlerMapping mappings) {
        Set<String> outside = new TreeSet<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            boolean annotated = AnnotatedElementUtils.hasAnnotation(handler.getMethod(), Access.class)
                    || AnnotatedElementUtils.hasAnnotation(handler.getBeanType(), Access.class);
            if (annotated && !mapping.getPatternValues().stream().allMatch(path -> path.startsWith("/api/"))) {
                outside.add(handler.getShortLogMessage());
            }
        });
        return outside;
    }
}
