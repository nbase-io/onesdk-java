package im.onecloud.onesdk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 발송 대상 — 정확히 하나를 고른다.
 *
 * <pre>{@code
 * Target.all();
 * Target.segment("seg_123");
 * Target.userIds("u1", "u2");               // ≤10,000
 * Target.deviceIds(List.of("d1"));
 * Target.recipients(Recipient.phone("01012345678"));
 * Target.filter(Map.of("op", "and", "rules", List.of(Map.of("field", "tags.grade", "cmp", "eq", "value", "VIP"))));
 * }</pre>
 */
public final class Target implements JsonWritable {
    private final String key;
    private final Object value;

    private Target(String key, Object value) {
        this.key = key;
        this.value = value;
    }

    public static Target all() {
        return new Target("all", Boolean.TRUE);
    }

    public static Target segment(String segmentId) {
        return new Target("segmentId", Check.notNull(segmentId, "segmentId"));
    }

    /** 필터 트리 {@code {"op": "and|or", "rules": [...]}}(서버 문서 architecture.md 8절). */
    public static Target filter(Map<String, ?> filterTree) {
        return new Target("filter", new LinkedHashMap<>(Check.notNull(filterTree, "filterTree")));
    }

    public static Target userIds(String... userIds) {
        return userIds(Arrays.asList(userIds));
    }

    public static Target userIds(Collection<String> userIds) {
        return new Target("userIds", copy(userIds, "userIds"));
    }

    public static Target deviceIds(String... deviceIds) {
        return deviceIds(Arrays.asList(deviceIds));
    }

    public static Target deviceIds(Collection<String> deviceIds) {
        return new Target("deviceIds", copy(deviceIds, "deviceIds"));
    }

    public static Target recipients(Recipient... recipients) {
        return recipients(Arrays.asList(recipients));
    }

    public static Target recipients(Collection<Recipient> recipients) {
        return new Target("recipients", copy(recipients, "recipients"));
    }

    private static <T> List<T> copy(Collection<T> items, String name) {
        Check.notNull(items, name);
        List<T> list = new ArrayList<>(items.size());
        for (T item : items) list.add(Check.notNull(item, name + " 항목"));
        return Collections.unmodifiableList(list);
    }

    /** 대상 종류(JSON 키): {@code all}, {@code segmentId}, {@code filter}, {@code userIds}, {@code deviceIds}, {@code recipients}. */
    public String getKind() {
        return key;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(key, value);
        return m;
    }

    @Override
    public String toString() {
        return "Target" + toMap();
    }
}
