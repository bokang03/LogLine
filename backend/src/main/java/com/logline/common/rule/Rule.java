package com.logline.common.rule;

/** 도메인이 지키는 규칙. 이름이 같은 오류 코드와 짝이다(common.error). 기능을 만들 때 더한다. */
public enum Rule {
    /** 다른 창에서 먼저 저장했다. */
    EDIT_CONFLICT,
    /** 값의 형식이나 길이가 틀렸다. */
    INVALID_INPUT,
    /** 필수 동의가 빠졌다. */
    CONSENT_REQUIRED,
    /** 서비스가 쓰는 주소다. */
    HANDLE_RESERVED,
    /** 이미 쓰거나 탈퇴한 주소다. */
    HANDLE_TAKEN,
    /** 이미 가입했다. */
    ALREADY_MEMBER,
    /** 이미지 용량을 다 썼다. */
    QUOTA_EXCEEDED,
    /** 지원하지 않거나 깨진 이미지다. */
    IMAGE_UNSUPPORTED,
    /** 이미지의 픽셀이나 프레임이 너무 많다. */
    IMAGE_TOO_LARGE,
    /** 요청이 너무 크다. */
    PAYLOAD_TOO_LARGE,
    /** 짧은 시간에 너무 많이 요청했다. */
    TOO_MANY_REQUESTS,
    /** 이미지를 저장하거나 읽을 수 없다. */
    STORAGE_UNAVAILABLE,
    /** 지금은 처리할 차례가 없다. */
    BUSY,
    /** 정화한 본문이 너무 길다. */
    BODY_TOO_LONG,
    /** 본문을 안전하게 정화할 수 없다. */
    SANITIZE_FAILED
}
