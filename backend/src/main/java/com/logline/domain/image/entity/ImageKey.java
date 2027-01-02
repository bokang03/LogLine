package com.logline.domain.image.entity;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.regex.Pattern;

/** 128비트 난수를 base64url로 적은 22자(설계 5.1). 저장소의 파일 이름도 이것으로만 만든다. */
public record ImageKey(String value) {

    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final SecureRandom RANDOM = new SecureRandom();

    public ImageKey {
        if (!isValid(value)) {
            throw new IllegalArgumentException("invalid image key");
        }
    }

    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    public static ImageKey random() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return new ImageKey(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
    }

    public String main() {
        return "images/" + value + "/main";
    }

    public String thumb() {
        return "images/" + value + "/thumb";
    }
}
