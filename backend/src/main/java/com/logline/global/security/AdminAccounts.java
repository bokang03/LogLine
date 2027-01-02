package com.logline.global.security;

import java.util.Arrays;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 설정 LOGLINE_ADMIN_ACCOUNTS의 "제공자:식별자" 목록. 비면 운영자가 없다. */
@Component
public class AdminAccounts {

    private static final Pattern ENTRY = Pattern.compile("(KAKAO|GOOGLE):[\\x21-\\x7E]{1,255}");

    private final Set<String> accounts;

    AdminAccounts(@Value("${logline.admin-accounts:}") String setting) {
        this.accounts = Arrays.stream(setting.split(",", -1))
                .map(String::strip)
                .filter(entry -> !entry.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        // 값은 메시지에 넣지 않는다.
        if (!accounts.stream().allMatch(entry -> ENTRY.matcher(entry).matches())) {
            throw new IllegalStateException(
                    "LOGLINE_ADMIN_ACCOUNTS는 KAKAO:식별자 또는 GOOGLE:식별자를 쉼표로 구분해 적어 주세요.");
        }
    }

    public boolean contains(String provider, String subject) {
        return accounts.contains(provider + ":" + subject);
    }
}
