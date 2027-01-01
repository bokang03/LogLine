package com.logline.image.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** alert=true인 ERROR 로그가 운영자 알림이다(설계 6장). */
final class Alerts {

    private static final Logger log = LoggerFactory.getLogger("com.logline.image");

    private Alerts() {
    }

    static void alert(String event, String message, Throwable cause) {
        log.atError().addKeyValue("event", event).addKeyValue("alert", true).setCause(cause).log(message);
    }

    static void note(String event, String message, Throwable cause) {
        log.atWarn().addKeyValue("event", event).setCause(cause).log(message);
    }
}
