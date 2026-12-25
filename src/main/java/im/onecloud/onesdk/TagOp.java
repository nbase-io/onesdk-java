package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 태그 연산(불변).
 *
 * <pre>{@code
 * User.builder("u1").tagOps(TagOp.set("grade", "VIP"), TagOp.increment("visit_count"), TagOp.append("interests", "shoes")).build();
 * }</pre>
 */
public final class TagOp implements JsonWritable {
    private final Map<String, Object> map;

    private TagOp(String op, String key, Object value, boolean hasValue) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("op", op);
        if (key != null) m.put("key", key);
        if (hasValue) m.put("value", value);
        this.map = Collections.unmodifiableMap(m);
    }

    private static String key(String key) {
        return Check.notNull(key, "key");
    }

    /** 값 설정. 값: 문자열 · 숫자 · boolean · ISO 시각 문자열 · 문자열/숫자 목록. */
    public static TagOp set(String key, Object value) {
        return new TagOp("set", key(key), value, true);
    }

    /** 값이 없을 때만 설정. */
    public static TagOp setOnce(String key, Object value) {
        return new TagOp("set_once", key(key), value, true);
    }

    public static TagOp unset(String key) {
        return new TagOp("unset", key(key), null, false);
    }

    public static TagOp increment(String key) {
        return increment(key, 1);
    }

    public static TagOp increment(String key, Number by) {
        return new TagOp("increment", key(key), Check.notNull(by, "by"), true);
    }

    /** 배열에 추가(중복 없이). */
    public static TagOp append(String key, Object value) {
        return new TagOp("append", key(key), value, true);
    }

    /** 배열에서 제거. */
    public static TagOp remove(String key, Object value) {
        return new TagOp("remove", key(key), value, true);
    }

    /** 모든 태그 지우기. */
    public static TagOp clearAll() {
        return new TagOp("clear_all", null, null, false);
    }

    @Override
    public Map<String, Object> toMap() {
        return map;
    }

    @Override
    public String toString() {
        return "TagOp" + map;
    }
}
