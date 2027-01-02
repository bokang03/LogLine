package com.logline.domain.account.dto.response;

public record SessionView(String state, String csrfToken, String signupProvider, MemberView member) {
}
