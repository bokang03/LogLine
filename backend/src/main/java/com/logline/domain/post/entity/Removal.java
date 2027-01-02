package com.logline.domain.post.entity;

/** 정화하면서 지운 것(설계 3.2). name은 사용자가 쓴 글이라 길이를 줄여 담고 로그에 남기지 않는다. */
public record Removal(Kind kind, String name, int count) {

    public enum Kind {
        TAG, ATTRIBUTE, STYLE, IMAGE
    }
}
