package com.logline.domain.post.entity;

import com.logline.domain.post.enums.PostMode;
import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import java.util.List;

/**
 * 저장할 글 한 벌. 본문은 정화기가 만든 것만 받는다. coverKey는 사용자가 고른 대표 이미지이며 없으면
 * null이다. imageKeys는 본문에 있는 이미지다.
 */
public record Content(PostMode mode, Title title, SanitizedBody body, String searchText, String summary, Tags tags,
        EventDate eventDate, String coverKey, List<String> imageKeys) {

    /** 대표 이미지: 고른 것, 없으면 본문의 첫 이미지, 그것도 없으면 null. */
    public String effectiveCoverKey() {
        return coverKey != null ? coverKey : imageKeys.isEmpty() ? null : imageKeys.getFirst();
    }

    /** 이 내용이 쓰는 이미지. 본문에 없는 대표 이미지도 쓰는 것이다. */
    public List<String> usedImageKeys() {
        if (coverKey == null || imageKeys.contains(coverKey)) {
            return imageKeys;
        }
        return java.util.stream.Stream.concat(imageKeys.stream(), java.util.stream.Stream.of(coverKey)).toList();
    }

    public void requireTitle() {
        if (title.isEmpty()) {
            throw RuleViolation.invalid("title", Reason.REQUIRED);
        }
    }

    /** 본문과 제목은 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "Content[" + mode + ", length=" + body.html().length() + "]";
    }
}
