package com.logline.global.exception;

import java.time.Duration;
import java.time.Instant;
import org.apache.catalina.session.TooManyActiveSessionsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 살아 있는 세션이 상한에 닿은 상태(설계 6장). 새 세션만 거절되고 알림은 5분에 한 번까지다. */
public final class SessionLimit {

    private static final Logger log = LoggerFactory.getLogger(SessionLimit.class);
    private static final Duration ALERT_INTERVAL = Duration.ofMinutes(5);
    private static Instant alerted;

    private SessionLimit() {
    }

    public static boolean reached(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof TooManyActiveSessionsException) {
                return true;
            }
        }
        return false;
    }

    public static synchronized void report() {
        Instant now = Instant.now();
        if (alerted != null && now.isBefore(alerted.plus(ALERT_INTERVAL))) {
            return;
        }
        alerted = now;
        log.atError().addKeyValue("event", "session_limit_reached").addKeyValue("alert", true)
                .log("the number of live sessions reached the limit");
    }
}
