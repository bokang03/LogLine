package com.logline.common.error;

import org.springframework.http.HttpStatus;

/** 이 작업에서 쓰는 오류 코드만 둔다. 기능별 코드는 해당 작업에서 더한다. */
public enum ErrorCode {

    INVALID_INPUT(HttpStatus.UNPROCESSABLE_CONTENT, "입력한 내용을 확인해 주세요."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "페이지를 찾을 수 없어요."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청이에요."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 점검 중이에요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "문제가 생겼어요. 아래 추적 ID와 함께 알려 주세요.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus status() {
        return status;
    }

    public String message() {
        return message;
    }
}
