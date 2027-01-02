package com.logline.domain.blog.entity;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import com.logline.global.exception.rule.Texts;
import java.util.Set;
import java.util.regex.Pattern;

/** `@` 뒤의 블로그 주소. 바꿀 수 없다. */
public record Handle(String value) {

    private static final Pattern FORMAT = Pattern.compile("[a-z0-9_]+");

    /** 서비스가 쓰는 이름(설계 3.3) */
    private static final Set<String> RESERVED = Set.of("admin", "administrator", "logline", "official", "support",
            "help", "login", "logout", "signup", "account", "api", "app", "www", "system", "root", "staff",
            "notice", "security", "privacy", "terms", "report", "reports");

    public Handle {
        Texts.line("handle", value, 3, 20);
        if (!FORMAT.matcher(value).matches()) {
            throw RuleViolation.invalid("handle", Reason.FORMAT);
        }
    }

    public boolean reserved() {
        return RESERVED.contains(value);
    }
}
