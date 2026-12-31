package com.logline.common.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice
class GlobalExceptionHandler {

    private static final String RETRY_AFTER_SECONDS = "30";

    @ExceptionHandler(Exception.class)
    ModelAndView handle(Exception error, HttpServletRequest request, HttpServletResponse response) {
        response.setContentType(ErrorPages.contentType());

        Optional<DatabaseFailure> database = DatabaseFailure.of(error);
        if (database.isPresent()) {
            ErrorCode code = ErrorCode.SERVICE_UNAVAILABLE;
            response.setHeader(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
            ErrorPages.alert(request, code, database.get().event(), error);
            return ErrorPages.render(request, code.status(), code, database.get().message());
        }

        // 없는 주소, 지원하지 않는 메서드처럼 Spring MVC가 상태를 정한 4xx
        if (error instanceof ErrorResponse known && known.getStatusCode().is4xxClientError()) {
            HttpStatusCode status = known.getStatusCode();
            ErrorCode code = status.value() == HttpStatus.NOT_FOUND.value()
                    ? ErrorCode.NOT_FOUND : ErrorCode.INVALID_INPUT;
            known.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            ErrorPages.note(request, code, "request_rejected");
            return ErrorPages.render(request, status, code, code.message());
        }

        ErrorCode code = ErrorCode.INTERNAL_ERROR;
        ErrorPages.alert(request, code, "unexpected_error", error);
        return ErrorPages.render(request, code.status(), code, code.message());
    }
}
