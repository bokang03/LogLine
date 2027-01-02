package com.logline.global.exception;

import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.Optional;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

/** 설계 6.5의 DB 장애 구분. 예외의 원인 사슬에서 SQLSTATE를 찾는다. */
enum DatabaseFailure {

    /** 연결 대기 초과, 연결 끊김(08xxx), 서버 종료(57P0x), 연결 수 초과(53300) */
    CONNECTION("db_connection_failed", ErrorCode.SERVICE_UNAVAILABLE, "30", "잠시 점검 중이에요."),
    /** 커밋 중 끊김. 반영됐는지 알 수 없다. */
    COMMIT_UNKNOWN("db_commit_unknown", ErrorCode.SERVICE_UNAVAILABLE, "30",
            "처리됐는지 확인하지 못했어요. 잠시 뒤 다시 확인해 주세요."),
    /** statement_timeout(57014) */
    SLOW_QUERY("db_statement_timeout", ErrorCode.SERVICE_UNAVAILABLE, "30", "잠시 점검 중이에요."),
    /** 다시 해 봐도 잠금을 얻지 못했다(55P03, 40P01). */
    BUSY("db_lock_conflict", ErrorCode.BUSY, "2", ErrorCode.BUSY.message());

    private final String event;
    private final ErrorCode code;
    private final String retryAfterSeconds;
    private final String message;

    DatabaseFailure(String event, ErrorCode code, String retryAfterSeconds, String message) {
        this.event = event;
        this.code = code;
        this.retryAfterSeconds = retryAfterSeconds;
        this.message = message;
    }

    String event() {
        return event;
    }

    ErrorCode code() {
        return code;
    }

    String retryAfterSeconds() {
        return retryAfterSeconds;
    }

    String message() {
        return message;
    }

    static Optional<DatabaseFailure> of(Throwable error) {
        boolean committing = false;
        boolean sqlFailure = false;
        boolean sqlState = false;
        for (Throwable t = error; t != null; t = t.getCause()) {
            // 트랜잭션 관리자가 커밋 실패에 붙이는 문구
            if (t.getMessage() != null && t.getMessage().contains("JDBC commit")) {
                committing = true;
            }
            if (t instanceof CannotGetJdbcConnectionException || t instanceof SQLTransientConnectionException) {
                return Optional.of(CONNECTION);
            }
            if (t instanceof SQLException failure) {
                sqlFailure = true;
                sqlState |= failure.getSQLState() != null;
            }
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                // 53300은 DB의 연결 수를 다 쓴 상태다(설계 6.5).
                if (state.startsWith("08") || state.startsWith("57P") || state.equals("53300")) {
                    return Optional.of(committing ? COMMIT_UNKNOWN : CONNECTION);
                }
                if (state.equals("55P03") || state.equals("40P01")) {
                    return Optional.of(BUSY);
                }
                if (state.equals("57014")) {
                    return Optional.of(SLOW_QUERY);
                }
            }
        }
        // 끊긴 연결로 커밋하면 풀이 SQLSTATE 없이 "Connection is closed"를 던진다.
        // 커밋이 아닐 때까지 넓히면 닫힌 연결을 잘못 쓰는 코드 오류가 "점검 중"으로 가려진다.
        return committing && sqlFailure && !sqlState ? Optional.of(COMMIT_UNKNOWN) : Optional.empty();
    }
}
