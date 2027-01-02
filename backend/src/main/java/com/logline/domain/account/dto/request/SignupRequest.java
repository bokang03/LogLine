package com.logline.domain.account.dto.request;

public record SignupRequest(String nickname, String handle, String blogName, Boolean terms, Boolean privacy,
        Boolean age14) {
}
