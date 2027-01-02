package com.logline.domain.post.dto.response;

import com.logline.domain.post.service.Saved;
import java.time.Instant;
import java.util.List;

public record PublishResult(long id, long version, Instant savedAt, String bodyHtml, List<Saved.Removed> removed,
        Instant publishedAt, ShareState share, boolean suspended) {
}
