package com.logline.global.exception;

import com.logline.global.exception.rule.InvalidField;
import com.logline.global.site.Site;
import com.logline.global.util.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.ModelAndView;

/**
 * 오류 응답과 오류 로그를 한곳에서 만든다. /api/ 요청에는 설계 3.1의 JSON, 그 밖에는 주소에 맞는 화면을
 * 보낸다.
 */
final class ErrorPages {

    private static final Logger log = LoggerFactory.getLogger(ErrorPages.class);

    private ErrorPages() {
    }

    static Object render(HttpServletRequest request, HttpStatusCode status, ErrorCode code, String message) {
        return render(request, status, code, message, Map.of(), List.of());
    }

    static Object render(HttpServletRequest request, HttpStatusCode status, ErrorCode code, String message,
            Map<String, Object> details, List<InvalidField> fields) {
        String traceId = TraceIdFilter.traceId(request);
        if (Site.isApi(request)) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("errorCode", code.name());
            body.put("message", message);
            body.put("traceId", traceId);
            body.put("fields", fields);
            body.put("details", details);
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
        }
        ModelAndView page = new ModelAndView(onAppSite(request) ? "error/app" : "error/blog");
        page.setStatus(status);
        page.addObject("message", message);
        page.addObject("errorCode", code.name());
        page.addObject("traceId", traceId);
        return page;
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
