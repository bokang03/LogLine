package com.logline.common.site;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 이 처리기가 응답하는 주소. 붙이지 않은 처리기는 어느 주소에서도 404다. */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface OnSite {

    Site[] value();
}
