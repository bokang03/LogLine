package com.logline.domain.account.entity;

/** 동의 한 건. 동의한 시각은 저장할 때 정한다. */
public record Consent(Type type, String documentVersion) {

    public enum Type {
        TERMS, PRIVACY, AGE_14
    }
}
