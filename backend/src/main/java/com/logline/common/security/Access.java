package com.logline.common.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** /api/ 처리기를 누가 부를 수 있는지. 붙이지 않으면 회원만 부를 수 있다. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface Access {

    Level value();

    enum Level {
        PUBLIC,
        /** 소셜 로그인을 마친 사람. 가입 전과 회원 모두 */
        SIGNED_IN,
        MEMBER
    }
}
