package com.logline.global.exception;

import com.logline.global.exception.rule.Rule;
import org.springframework.http.HttpStatus;

/** 설계 3장의 오류 코드와 상태, 사용자에게 보여줄 문구. */
public enum ErrorCode {

    INVALID_INPUT(HttpStatus.UNPROCESSABLE_CONTENT, "입력한 내용을 확인해 주세요."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "페이지를 찾을 수 없어요."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청이에요."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "지원하지 않는 요청이에요."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "잠시 점검 중이에요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "문제가 생겼어요. 아래 추적 ID와 함께 알려 주세요."),
    STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "이미지를 저장하지 못했어요. 글은 그대로 저장돼요."),
    BUSY(HttpStatus.SERVICE_UNAVAILABLE, "다른 작업을 처리하고 있어요. 잠시 뒤 다시 시도해 주세요."),
    LOGIN_REQUIRED(HttpStatus.UNAUTHORIZED, "로그인이 필요해요."),
    /** 화면 이동으로 답한다(설계 3.3). */
    LOGIN_FAILED(HttpStatus.SEE_OTHER, "로그인하지 못했어요. 다시 시도해 주세요."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "요청을 확인하지 못했어요. 새로고침한 뒤 다시 시도해 주세요."),
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "요청이 너무 많아요. 잠시 뒤 다시 시도해 주세요."),
    ALREADY_MEMBER(HttpStatus.CONFLICT, "이미 가입했어요."),
    HANDLE_TAKEN(HttpStatus.CONFLICT, "이미 쓰고 있는 주소예요."),
    CONSENT_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "필수 항목에 동의해 주세요."),
    HANDLE_RESERVED(HttpStatus.UNPROCESSABLE_CONTENT, "쓸 수 없는 주소예요."),
    CONFIRM_REQUIRED(HttpStatus.UNPROCESSABLE_CONTENT, "확인이 필요해요."),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "내용이 너무 커요."),
    BODY_TOO_LONG(HttpStatus.UNPROCESSABLE_CONTENT, "본문이 너무 길어요."),
    SANITIZE_FAILED(HttpStatus.UNPROCESSABLE_CONTENT,
            "처리할 수 없는 내용이 있어요. 최근에 붙여 넣은 부분을 확인해 주세요."),
    EDIT_CONFLICT(HttpStatus.CONFLICT, "다른 창에서 먼저 저장한 내용이 있어요."),
    POST_TRASHED(HttpStatus.CONFLICT, "휴지통에 있는 글이에요."),
    NOT_PUBLISHED(HttpStatus.CONFLICT, "아직 발행하지 않은 글이에요."),
    SHARING_BLOCKED(HttpStatus.CONFLICT, "게시가 중단되어 공개 범위를 넓힐 수 없어요."),
    NOT_UNLISTED(HttpStatus.CONFLICT, "링크 공유 상태가 아니에요."),
    PREVIEW_UNAVAILABLE(HttpStatus.CONFLICT, "미리 볼 내용이 없어요."),
    NOT_IN_TRASH(HttpStatus.CONFLICT, "휴지통에 없는 글이에요."),
    QUOTA_EXCEEDED(HttpStatus.CONFLICT, "이미지 용량 1GB를 다 썼어요."),
    IMAGE_UNSUPPORTED(HttpStatus.UNPROCESSABLE_CONTENT, "지원하지 않는 이미지예요."),
    IMAGE_TOO_LARGE(HttpStatus.UNPROCESSABLE_CONTENT, "이미지가 너무 커요. 5,000만 픽셀까지 올릴 수 있어요."),
    LIMIT_EXCEEDED(HttpStatus.CONFLICT, "더 만들 수 없어요."),
    SLUG_TAKEN(HttpStatus.CONFLICT, "다른 타임라인이 쓰고 있는 이름이에요."),
    ALREADY_RESOLVED(HttpStatus.CONFLICT, "이미 처리한 신고예요."),
    CSS_INVALID(HttpStatus.UNPROCESSABLE_CONTENT, "CSS를 해석할 수 없어요.");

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

    /** default를 두지 않아 짝을 빠뜨리면 컴파일되지 않는다. */
    public static ErrorCode of(Rule rule) {
        return switch (rule) {
            case EDIT_CONFLICT -> EDIT_CONFLICT;
            case INVALID_INPUT -> INVALID_INPUT;
            case CONSENT_REQUIRED -> CONSENT_REQUIRED;
            case HANDLE_RESERVED -> HANDLE_RESERVED;
            case HANDLE_TAKEN -> HANDLE_TAKEN;
            case ALREADY_MEMBER -> ALREADY_MEMBER;
            case QUOTA_EXCEEDED -> QUOTA_EXCEEDED;
            case IMAGE_UNSUPPORTED -> IMAGE_UNSUPPORTED;
            case IMAGE_TOO_LARGE -> IMAGE_TOO_LARGE;
            case PAYLOAD_TOO_LARGE -> PAYLOAD_TOO_LARGE;
            case TOO_MANY_REQUESTS -> TOO_MANY_REQUESTS;
            case STORAGE_UNAVAILABLE -> STORAGE_UNAVAILABLE;
            case BUSY -> BUSY;
            case PREVIEW_UNAVAILABLE -> PREVIEW_UNAVAILABLE;
            case BODY_TOO_LONG -> BODY_TOO_LONG;
            case SANITIZE_FAILED -> SANITIZE_FAILED;
            case NOT_FOUND -> NOT_FOUND;
            case LOGIN_REQUIRED -> LOGIN_REQUIRED;
            case POST_TRASHED -> POST_TRASHED;
            case NOT_PUBLISHED -> NOT_PUBLISHED;
            case SHARING_BLOCKED -> SHARING_BLOCKED;
            case NOT_UNLISTED -> NOT_UNLISTED;
            case NOT_IN_TRASH -> NOT_IN_TRASH;
        };
    }

    /** Spring MVC나 필터가 상태만 정한 응답의 코드. */
    static ErrorCode ofStatus(int status) {
        return switch (status) {
            case 401 -> LOGIN_REQUIRED;
            case 403 -> CSRF_INVALID;
            case 404 -> NOT_FOUND;
            case 405 -> METHOD_NOT_ALLOWED;
            case 406 -> NOT_ACCEPTABLE;
            case 413 -> PAYLOAD_TOO_LARGE;
            case 429 -> TOO_MANY_REQUESTS;
            case 503 -> SERVICE_UNAVAILABLE;
            default -> status < 500 ? INVALID_INPUT : INTERNAL_ERROR;
        };
    }
}
