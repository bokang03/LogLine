package com.logline.global.security;

/**
 * 로그인 시작의 제한(설계 3.3). 세션 조회와 횟수를 따로 센다.
 * RateLimiter 빈과 섞이지 않게 타입을 나눈다.
 */
public record LoginStartLimit(RateLimiter limiter) {
}
