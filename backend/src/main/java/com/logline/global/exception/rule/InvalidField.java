package com.logline.global.exception.rule;

/** 틀린 칸과 이유(설계 3.1의 fields). */
public record InvalidField(String name, Reason reason) {

    public enum Reason {
        REQUIRED, TOO_SHORT, TOO_LONG, TOO_MANY, FORMAT, RANGE
    }
}
