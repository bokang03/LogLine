package com.logline.domain.post.dto.response;

import com.logline.domain.post.service.ReadPost;
import java.time.Instant;

public record Detail(long id, long version, String state, Instant savedAt, ReadPost.Editing editing, boolean hasDraft,
        Instant publishedAt, ShareState share, Instant trashedAt, ReadPost.Suspended suspension) {
}
