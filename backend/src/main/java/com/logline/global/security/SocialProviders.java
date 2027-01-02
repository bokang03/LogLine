package com.logline.global.security;

import java.util.Map;

/** 제공자의 주소. 시작할 때 접속하지 않도록 issuer에서 읽지 않고 직접 적는다(설계 6.5). */
public record SocialProviders(Map<String, Provider> byId) {

    public record Provider(String authorizationUri, String tokenUri, String jwkSetUri, String issuer,
            boolean secretInBody) {
    }

    static SocialProviders real() {
        return new SocialProviders(Map.of(
                "kakao", new Provider("https://kauth.kakao.com/oauth/authorize",
                        "https://kauth.kakao.com/oauth/token",
                        "https://kauth.kakao.com/.well-known/jwks.json", "https://kauth.kakao.com", true),
                "google", new Provider("https://accounts.google.com/o/oauth2/v2/auth",
                        "https://oauth2.googleapis.com/token",
                        "https://www.googleapis.com/oauth2/v3/certs", "https://accounts.google.com", false)));
    }
}
