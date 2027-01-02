package com.logline.domain.account.dto.response;

public record MemberView(String nickname, String handle, String blogUrl, boolean admin) {
}
