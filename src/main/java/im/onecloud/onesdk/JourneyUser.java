package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 여정 트리거 대상({@code {"userId", "props"?}}, 불변). */
public final class JourneyUser implements JsonWritable {
    private final String userId;
    private final Map<String, Object> props;

    private JourneyUser(String userId, Map<String, ?> props) {
        if (userId == null || userId.isEmpty()) throw Check.invalid("JourneyUser: userId 가 필요합니다");
        this.userId = userId;
        this.props = props == null ? Collections.emptyMap() : Collections.unmodifiableMap(new LinkedHashMap<>(props));
    }

    public static JourneyUser of(String userId) {
        return new JourneyUser(userId, null);
    }

    /** props 는 여정 안에서 {@code {{ event.props.<키> }}} 로 쓴다. */
    public static JourneyUser of(String userId, Map<String, ?> props) {
        return new JourneyUser(userId, props);
    }

    public String getUserId() {
        return userId;
    }

    public Map<String, Object> getProps() {
        return props;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", userId);
        if (!props.isEmpty()) m.put("props", props);
        return m;
    }
}
