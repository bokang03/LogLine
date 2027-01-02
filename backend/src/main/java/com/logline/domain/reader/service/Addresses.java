package com.logline.domain.reader.service;

import java.util.OptionalLong;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 주소에서 온 값. 형식이 아니면 DB에 묻지 않고 없는 주소로 답한다. */
public final class Addresses {

    private static final Pattern HANDLE = Pattern.compile("[a-z0-9_]{3,20}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{22}");
    private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]{0,17}");

    private Addresses() {
    }

    /** 이유와 관계없이 같은 404다. */
    public static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    public static String handle(String value) {
        if (!HANDLE.matcher(value).matches()) {
            throw notFound();
        }
        return value;
    }

    /** 이미지 키와 공유 토큰은 22자다. */
    public static String key(String value) {
        if (!KEY.matcher(value).matches()) {
            throw notFound();
        }
        return value;
    }

    public static OptionalLong number(String value) {
        return value != null && NUMBER.matcher(value).matches()
                ? OptionalLong.of(Long.parseLong(value))
                : OptionalLong.empty();
    }
}
