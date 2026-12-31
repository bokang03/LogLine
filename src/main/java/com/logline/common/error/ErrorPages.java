package com.logline.common.error;

import com.logline.common.trace.TraceIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.ModelAndView;

/** 오류 화면과 오류 로그를 한곳에서 만든다. HTMX 요청에는 조각만 보낸다. */
final class ErrorPages {

    private static final Logger log = LoggerFactory.getLogger(ErrorPages.class);

    private ErrorPages() {
    }

    static ModelAndView render(HttpServletRequest request, HttpStatusCode status, ErrorCode code, String message) {
        String view = "true".equals(request.getHeader("HX-Request")) ? "error/fragment :: error" : "error/page";
        ModelAndView page = new ModelAndView(view);
        page.setStatus(status);
        page.addObject("message", message);
        page.addObject("errorCode", code.name());
        page.addObject("traceId", TraceIdFilter.traceId(request));
        return page;
    }

    /** 내용 협상과 관계없이 HTML로 보낸다. */
    static String contentType() {
        return MediaType.TEXT_HTML_VALUE;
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
