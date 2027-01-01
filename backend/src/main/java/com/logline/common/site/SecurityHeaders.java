package com.logline.common.site;

import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 설계 1.3의 응답 헤더. 값은 여기에서만 정하고 setHeader로 써서 두 번 붙지 않는다. */
@Component
class SecurityHeaders {

    private final Map<String, String> blog = new LinkedHashMap<>();
    private final Map<String, String> app = new LinkedHashMap<>();

    SecurityHeaders(SiteAddresses addresses) {
        blog.put("Content-Security-Policy", "default-src 'none'; script-src 'none'; style-src 'self'; "
                + "style-src-attr 'unsafe-inline'; img-src 'self'; font-src 'self'; base-uri 'none'; "
                + "form-action 'none'; frame-ancestors 'none'");
        blog.put("Referrer-Policy", "strict-origin-when-cross-origin");
        blog.put("X-Content-Type-Options", "nosniff");
        blog.put("Cache-Control", "private, no-store");

        app.put("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; "
                + "style-src-attr 'unsafe-inline'; img-src 'self' blob:; font-src 'self'; connect-src 'self'; "
                + "frame-src " + addresses.blogOrigin() + "; base-uri 'none'; form-action 'self'; "
                + "object-src 'none'; frame-ancestors 'none'");
        app.put("Referrer-Policy", "strict-origin-when-cross-origin");
        app.put("X-Content-Type-Options", "nosniff");
        app.put("Cross-Origin-Opener-Policy", "same-origin");
        app.put("Cache-Control", "no-store");
    }

    /** 정적 파일은 처리기가 Cache-Control만 1년 캐시로 바꾼다. */
    void apply(Site site, HttpServletResponse response) {
        (site == Site.APP ? app : blog).forEach(response::setHeader);
    }
}
