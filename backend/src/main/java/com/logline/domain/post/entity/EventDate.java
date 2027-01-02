package com.logline.domain.post.entity;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.regex.Pattern;

/** 경험일. 1900-01-01부터 오늘(KST)까지. */
public record EventDate(LocalDate value) {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final LocalDate FIRST = LocalDate.of(1900, 1, 1);
    private static final Pattern FORM = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    /** 없으면 null. */
    public static EventDate of(String raw, Instant now) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        if (!FORM.matcher(raw).matches()) {
            throw RuleViolation.invalid("eventDate", Reason.FORMAT);
        }
        LocalDate date;
        try {
            date = LocalDate.parse(raw);
        } catch (DateTimeException e) {
            throw RuleViolation.invalid("eventDate", Reason.FORMAT);
        }
        if (date.isBefore(FIRST) || date.isAfter(LocalDate.ofInstant(now, KOREA))) {
            throw RuleViolation.invalid("eventDate", Reason.RANGE);
        }
        return new EventDate(date);
    }
}
