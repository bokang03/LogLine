package com.logline.global.site;

import jakarta.servlet.http.HttpServletRequest;

/** 같은 애플리케이션이 Host로 나누어 응답하는 두 주소(설계 1.1). */
public enum Site {
    /** 블로그 주소. 쿠키와 스크립트가 없고 읽기만 한다. */
    BLOG,
    /** 작업 주소. 로그인, 글쓰기, 관리. */
    APP;

    /** SiteFilter가 정한 값을 담는 요청 속성. */
    static final String ATTRIBUTE = Site.class.getName();

    /** 처음 받은 경로가 /api/로 시작했는지 담는 요청 속성. */
    static final String API_ATTRIBUTE = Site.class.getName() + ".api";

    /** /api/ 요청은 어디에서 거부되든 JSON으로 답한다(설계 3.1). */
    public static boolean isApi(HttpServletRequest request) {
        return request.getAttribute(API_ATTRIBUTE) != null;
    }

    /** 이 요청의 주소. 필터를 지나지 않은 요청이면 null이다. */
    public static Site of(HttpServletRequest request) {
        return (Site) request.getAttribute(ATTRIBUTE);
    }
}
