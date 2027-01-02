package com.logline.post.domain;

import java.time.Instant;

/** 게시 중단. */
public record Suspension(Instant since, String reason) {
}
