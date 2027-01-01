package com.logline.common.error;

import com.logline.common.site.JsonErrors;
import com.logline.common.site.Site;
import com.logline.common.trace.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.ModelAndView;

/**
 * 오류 응답과 오류 로그를 한곳에서 만든다. (JSON) 주소에는 JSON, 작업 주소의 HTMX 요청에는 조각,
 * 그 밖에는 주소에 맞는 화면을 보낸다. 작업 화면 틀(스크립트 있음)은 작업 주소에만 쓴다.
 */
final class ErrorPages {

    private static final Logger log = LoggerFactory.getLogger(ErrorPages.class);

    private ErrorPages() {
    }

    static Object render(HttpServletRequest request, HttpStatusCode status, ErrorCode code, String message) {
        String traceId = TraceIdFilter.traceId(request);
        if (request.getAttribute(JsonErrors.ATTRIBUTE) != null) {
            Map<String, String> body = new LinkedHashMap<>();
            body.put("errorCode", code.name());
            body.put("message", message);
            body.put("traceId", traceId);
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
        }
        ModelAndView page = new ModelAndView(view(request));
        page.setStatus(status);
        page.addObject("message", message);
        page.addObject("errorCode", code.name());
        page.addObject("traceId", traceId);
        return page;
    }

    private static String view(HttpServletRequest request) {
        if (!onAppSite(request)) {
            return "error/blog";
        }
        return "true".equals(request.getHeader("HX-Request")) ? "error/fragment :: error" : "error/app";
    }

    static boolean onAppSite(HttpServletRequest request) {
        return Site.of(request) == Site.APP;
    }

    /** alert=true인 ERROR 로그가 운영자 알림이다(설계 6장). */
    static void alert(HttpServletRequest request, ErrorCode code, String event, Throwable error) {
        add(log.atError(), request, code, event)
                .addKeyValue("alert", true)
                .setCause(error)
                .log("request failed");
    }

    static void note(HttpServletRequest request, ErrorCode code, String event) {
        add(log.atInfo(), request, code, event).log("request rejected");
    }

    private static LoggingEventBuilder add(
            LoggingEventBuilder builder, HttpServletRequest request, ErrorCode code, String event) {
        return builder
                .addKeyValue("event", event)
                .addKeyValue("errorCode", code.name())
                .addKeyValue("elapsedMs", TraceIdFilter.elapsedMs(request));
    }
}
