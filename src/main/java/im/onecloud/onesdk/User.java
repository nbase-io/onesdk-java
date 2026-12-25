package im.onecloud.onesdk;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 사용자 프로필 · 태그 · 동의({@code POST /v1/track} 의 {@code users} 항목, 불변).
 *
 * <pre>{@code
 * User.builder("u1")
 *     .email("a@example.com").phone("+821012345678").birthDate(LocalDate.of(1990, 1, 2))
 *     .tag("grade", "VIP")                    // 또는 .tagOps(TagOp.increment("visit_count"))
 *     .consent("sms", true)
 *     .build();
 * }</pre>
 */
public final class User implements JsonWritable {
    private final Map<String, Object> map;
    private final String userId;

    private User(Builder b) {
        this.userId = b.userId;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", b.userId);
        if (!b.profile.isEmpty()) m.put("profile", new LinkedHashMap<>(b.profile));
        if (!b.tagOps.isEmpty()) {
            List<Object> ops = new ArrayList<>();
            for (TagOp op : b.tagOps) ops.add(op.toMap());
            m.put("tags", ops);
        } else if (!b.tags.isEmpty()) {
            m.put("tags", new LinkedHashMap<>(b.tags));
        }
        if (!b.consent.isEmpty()) m.put("consent", new LinkedHashMap<>(b.consent));
        this.map = Collections.unmodifiableMap(m);
    }

    public static Builder builder(String userId) {
        return new Builder(userId);
    }

    public String getUserId() {
        return userId;
    }

    @Override
    public Map<String, Object> toMap() {
        return map;
    }

    @Override
    public String toString() {
        return "User" + map;
    }

    /** {@link User} 빌더. 태그는 {@link #tag}(값 설정 맵) 또는 {@link #tagOps}(연산 목록) 중 하나만 쓴다. */
    public static final class Builder {
        private final String userId;
        private final Map<String, Object> profile = new LinkedHashMap<>();
        private final Map<String, Object> tags = new LinkedHashMap<>();
        private final List<TagOp> tagOps = new ArrayList<>();
        private final Map<String, Object> consent = new LinkedHashMap<>();

        private Builder(String userId) {
            if (userId == null || userId.isEmpty()) throw Check.invalid("User: userId 가 필요합니다");
            this.userId = userId;
        }

        public Builder email(String email) { return profile("email", email); }
        /** E.164 권장(국내 010… 도 받아 +82 로 정규화). */
        public Builder phone(String phone) { return profile("phone", phone); }
        public Builder name(String name) { return profile("name", name); }
        public Builder birthDate(LocalDate birthDate) { return profile("birthDate", birthDate == null ? null : birthDate.toString()); }
        /** {@code YYYY-MM-DD}. */
        public Builder birthDate(String birthDate) { return profile("birthDate", birthDate); }
        /** IANA 시간대(예: {@code Asia/Seoul}). */
        public Builder timezone(String timezone) { return profile("timezone", timezone); }
        /** ISO 3166-1 alpha-2(예: {@code KR}). */
        public Builder country(String country) { return profile("country", country); }
        /** BCP 47(예: {@code ko}). */
        public Builder language(String language) { return profile("language", language); }

        /** 프로필 필드를 JSON 키 이름 그대로 넣는다. null 은 빼고 보낸다. */
        public Builder profile(String key, Object value) {
            Check.notNull(key, "key");
            if (value == null) profile.remove(key);
            else profile.put(key, value);
            return this;
        }

        /** 태그 값 설정({@code tags} 맵). */
        public Builder tag(String key, Object value) {
            if (!tagOps.isEmpty()) throw Check.invalid("tag 와 tagOps 는 함께 쓸 수 없습니다");
            tags.put(Check.notNull(key, "key"), value);
            return this;
        }

        public Builder tags(Map<String, ?> values) {
            if (values != null) values.forEach(this::tag);
            return this;
        }

        /** 태그 연산 목록. */
        public Builder tagOps(TagOp... ops) {
            return tagOps(Arrays.asList(ops));
        }

        public Builder tagOps(Collection<TagOp> ops) {
            if (!tags.isEmpty()) throw Check.invalid("tag 와 tagOps 는 함께 쓸 수 없습니다");
            for (TagOp op : ops) tagOps.add(Check.notNull(op, "op"));
            return this;
        }

        /** 마케팅 수신 동의. channel: {@code push}, {@code sms}, {@code kakao}, {@code email}, {@code night}. */
        public Builder consent(String channel, boolean granted) {
            consent.put(Check.notNull(channel, "channel"), granted);
            return this;
        }

        public User build() {
            return new User(this);
        }
    }
}
