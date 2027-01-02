package com.logline.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/** 미리보기 토큰(설계 5.4): 글 번호, 종류, 만료 시각과 그 서명. */
@Component
public class PreviewTokens {

    public static final Duration VALID = Duration.ofMinutes(10);

    private static final String PURPOSE = "preview";
    private static final Pattern FORM = Pattern.compile("([1-9][0-9]{0,17})\\.([DP])\\.([0-9]{1,12})\\.([A-Za-z0-9_-]{22})");

    public record Preview(long postId, boolean draft) {
    }

    public record Issued(String token, Instant expiresAt) {
        @Override
        public String toString() {
            return "Issued";
        }
    }

    private final Signatures signatures;
    private final Clock clock;

    PreviewTokens(Signatures signatures, Clock clock) {
        this.signatures = signatures;
        this.clock = clock;
    }

    public Issued issue(long postId, boolean draft) {
        long expires = clock.instant().plus(VALID).getEpochSecond();
        String kind = draft ? "D" : "P";
        String signature = signatures.sign(PURPOSE, Long.toString(postId), kind, Long.toString(expires));
        return new Issued(postId + "." + kind + "." + expires + "." + signature, Instant.ofEpochSecond(expires));
    }

    /** 틀렸거나 만료됐으면 빈 값. */
    public Optional<Preview> verify(String token) {
        Matcher parts = FORM.matcher(token == null ? "" : token);
        if (!parts.matches()
                || !signatures.matches(parts.group(4), PURPOSE, parts.group(1), parts.group(2), parts.group(3))
                || clock.instant().getEpochSecond() >= Long.parseLong(parts.group(3))) {
            return Optional.empty();
        }
        return Optional.of(new Preview(Long.parseLong(parts.group(1)), parts.group(2).equals("D")));
    }
}
