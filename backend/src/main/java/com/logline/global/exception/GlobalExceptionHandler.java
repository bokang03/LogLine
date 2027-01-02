package com.logline.global.exception;

import com.logline.global.exception.rule.RuleViolation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Optional;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@ControllerAdvice
class GlobalExceptionHandler {

    @ExceptionHandler(RuleViolation.class)
    Object rule(RuleViolation violation, HttpServletRequest request) {
        ErrorCode code = ErrorCode.of(violation.rule());
        ErrorPages.note(request, code, "rule_violation");
        return ErrorPages.render(request, code.status(), code, code.message(), violation.details(),
                violation.fields());
    }

    /** 해석할 수 없는 JSON과 형식이 틀린 값은 422다(설계 3.1). */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    Object unreadable(HttpServletRequest request) {
        ErrorCode code = ErrorCode.INVALID_INPUT;
        ErrorPages.note(request, code, "request_rejected");
        return ErrorPages.render(request, code.status(), code, code.message());
    }

    /** 잘못된 % 표기처럼 해석할 수 없는 쿼리 값은 서버 오류가 아니다. */
    @ExceptionHandler(InvalidParameterException.class)
    Object undecodable(HttpServletRequest request) {
        return unreadable(request);
    }

    @ExceptionHandler(Exception.class)
    Object handle(Exception error, HttpServletRequest request, HttpServletResponse response) {
        Optional<DatabaseFailure> database = DatabaseFailure.of(error);
        if (database.isPresent()) {
            ErrorCode code = database.get().code();
            response.setHeader(HttpHeaders.RETRY_AFTER, database.get().retryAfterSeconds());
            // 잠금 충돌은 다시 시도하면 되는 정상적인 경합이라 운영자를 부르지 않는다.
            if (database.get() == DatabaseFailure.BUSY) {
                ErrorPages.note(request, code, database.get().event());
            } else {
                ErrorPages.alert(request, code, database.get().event(), error);
            }
            return ErrorPages.render(request, code.status(), code, database.get().message());
        }

        if (SessionLimit.reached(error)) {
            ErrorCode code = ErrorCode.SERVICE_UNAVAILABLE;
            response.setHeader(HttpHeaders.RETRY_AFTER, "30");
            SessionLimit.report();
            return ErrorPages.render(request, code.status(), code, code.message());
        }

        // 없는 주소, 지원하지 않는 메서드처럼 Spring MVC가 상태를 정한 4xx
        if (error instanceof ErrorResponse known && known.getStatusCode().is4xxClientError()) {
            ErrorCode code = ErrorCode.ofStatus(known.getStatusCode().value());
            known.getHeaders().forEach((name, values) -> values.forEach(value -> response.addHeader(name, value)));
            ErrorPages.note(request, code, "request_rejected");
            return ErrorPages.render(request, code.status(), code, code.message());
        }

        ErrorCode code = ErrorCode.INTERNAL_ERROR;
        ErrorPages.alert(request, code, "unexpected_error", error);
        return ErrorPages.render(request, code.status(), code, code.message());
    }
}
