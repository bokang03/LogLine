package com.logline.domain.account.dto.response;

import com.logline.domain.account.repository.AccountQueries;
import java.time.Instant;
import java.util.List;

public record AccountView(String provider, String nickname, String handle, Instant joinedAt,
        List<AccountQueries.Consent> consents, long usedBytes, long quotaBytes) {
}
