package com.logline.domain.image.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** alert=true인 ERROR 로그가 운영자 알림이다(설계 6장). */
public final class Alerts {

    private static final Logger log = LoggerFactory.getLogger("com.logline.domain.image");

    private Alerts() {
    }

    public static void alert(String event, String message, Throwable cause) {
        log.atError().addKeyValue("event", event).addKeyValue("alert", true).setCause(cause).log(message);
    }

    /** use는 upload나 view다. */
    public static void tempSpaceLow(String use) {
        log.atError().addKeyValue("event", "temp_space_low").addKeyValue("use", use).addKeyValue("alert", true)
                .log("not enough temporary space");
    }

    public static void note(String event, String message, Throwable cause) {
        log.atWarn().addKeyValue("event", event).setCause(cause).log(message);
    }
}
