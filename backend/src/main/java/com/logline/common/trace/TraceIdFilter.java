package com.logline.common.trace;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 요청마다 추적 ID를 만들어 헤더, 로그(MDC), 오류 화면이 같은 값을 쓰게 한다. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Trace-Id";
    private static final String ID = TraceIdFilter.class.getName() + ".traceId";
    private static final String STARTED = TraceIdFilter.class.getName() + ".startedNanos";

    public static String traceId(HttpServletRequest request) {
        String id = (String) request.getAttribute(ID);
        if (id == null) {
            id = UUID.randomUUID().toString();
            request.setAttribute(ID, id);
            request.setAttribute(STARTED, System.nanoTime());
        }
        return id;
    }

    public static long elapsedMs(HttpServletRequest request) {
        Long started = (Long) request.getAttribute(STARTED);
        return started == null ? 0 : (System.nanoTime() - started) / 1_000_000;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = traceId(request);
        response.setHeader(HEADER, id);
        MDC.put("traceId", id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("traceId");
        }
    }
}
