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
    ALREADY_MEMBER
}
