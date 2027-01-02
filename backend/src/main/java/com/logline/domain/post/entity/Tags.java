package com.logline.domain.post.entity;

import com.logline.global.exception.rule.InvalidField.Reason;
import com.logline.global.exception.rule.RuleViolation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 태그. 최대 10개, 각 1~20자. 앞의 #을 지우고 대소문자만 다른 것은 처음 것 하나로 합친다. */
public record Tags(List<Tag> list) {

    private static final int MAX_COUNT = 10;
    private static final int MAX_LENGTH = 20;

    /** key는 대소문자를 무시하고 비교하는 값 */
    public record Tag(String name, String key) {
    }

    public static Tags of(List<String> raw) {
        Map<String, Tag> tags = new LinkedHashMap<>();
        for (String value : raw == null ? List.<String>of() : raw) {
            if (value == null) {
                throw RuleViolation.invalid("tags", Reason.REQUIRED);
            }
            String name = PlainText.clean(value);
            while (name.startsWith("#")) {
                name = name.substring(1).strip();
            }
            if (name.isEmpty()) {
                throw RuleViolation.invalid("tags", Reason.TOO_SHORT);
            }
            if (PlainText.length(name) > MAX_LENGTH) {
                throw RuleViolation.invalid("tags", Reason.TOO_LONG);
            }
            String key = name.toLowerCase(Locale.ROOT);
            tags.putIfAbsent(key, new Tag(name, key));
            if (tags.size() > MAX_COUNT) {
                throw RuleViolation.invalid("tags", Reason.TOO_MANY);
            }
        }
        return new Tags(List.copyOf(new ArrayList<>(tags.values())));
    }

    public List<String> names() {
        return list.stream().map(Tag::name).toList();
    }

    /** 설계 2장: 태그마다 앞뒤에 줄바꿈을 넣어 이어 붙인다. */
    public String searchText() {
        StringBuilder text = new StringBuilder();
        list.forEach(tag -> text.append('\n').append(tag.key()).append('\n'));
        return text.toString();
    }

    @Override
    public String toString() {
        return "Tags[count=" + list.size() + "]";
    }
}
