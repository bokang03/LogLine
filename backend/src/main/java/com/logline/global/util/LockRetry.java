package com.logline.global.util;

import java.sql.SQLException;
import java.time.Duration;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 설계 1.8. 잠금 대기 초과(55P03)나 교착(40P01)이면 200ms 뒤 트랜잭션 전체를 한 번 다시 한다.
 * 또 실패하면 예외가 그대로 나가 503 BUSY가 된다. 다른 트랜잭션 안에서 부르지 않는다.
 */
@Component
public class LockRetry {

    private static final Logger log = LoggerFactory.getLogger(LockRetry.class);
    private static final Duration PAUSE = Duration.ofMillis(200);

    private final TransactionTemplate transaction;

    LockRetry(TransactionTemplate transaction) {
        this.transaction = transaction;
    }

    public <T> T inTransaction(Supplier<T> work) {
        try {
            return transaction.execute(status -> work.get());
        } catch (RuntimeException first) {
            if (!isLockConflict(first)) {
                throw first;
            }
            log.atInfo().addKeyValue("event", "db_lock_retry").log("retrying transaction");
            try {
                Thread.sleep(PAUSE);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw first;
            }
            return transaction.execute(status -> work.get());
        }
    }

    private static boolean isLockConflict(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SQLException sql
                    && ("55P03".equals(sql.getSQLState()) || "40P01".equals(sql.getSQLState()))) {
                return true;
            }
        }
        return false;
    }
}
