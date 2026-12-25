package im.onecloud.onesdk;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 서버 이벤트({@code POST /v1/track} 의 {@code events} 항목, 불변).
 * 중복 제거용 {@code id}(UUID v4)와 {@code ts}(만든 시각)는 지정하지 않으면 자동으로 채운다.
 *
 * <pre>{@code
 * Event.of("u1", "order_completed", Map.of("revenue", 39000, "currency", "KRW"));
 * Event.builder("u1", "cart_viewed").prop("items", 3).deviceId("d-1").timestamp(Instant.now()).build();
 * }</pre>
 */
public final class Event implements JsonWritable {
    private final String id;
    private final String userId;
    private final String deviceId;
    private final String name;
    private final Map<String, Object> props;
    private final Instant timestamp;

    private Event(Builder b) {
        this.id = b.id != null ? b.id : UUID.randomUUID().toString();
        this.userId = b.userId;
        this.deviceId = b.deviceId;
        this.name = b.name;
        this.props = Collections.unmodifiableMap(new LinkedHashMap<>(b.props));
        this.timestamp = b.timestamp != null ? b.timestamp : Instant.now();
    }

    public static Event of(String userId, String name) {
        return builder(userId, name).build();
    }

    public static Event of(String userId, String name, Map<String, ?> props) {
        return builder(userId, name).props(props).build();
    }

    public static Builder builder(String userId, String name) {
        return new Builder(userId, name);
    }

    public String getId() { return id; }
    public String getUserId() { return userId; }
    public String getDeviceId() { return deviceId; }
    public String getName() { return name; }
    public Map<String, Object> getProps() { return props; }
    public Instant getTimestamp() { return timestamp; }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("userId", userId);
        if (deviceId != null) m.put("deviceId", deviceId);
        m.put("name", name);
        if (!props.isEmpty()) m.put("props", props);
        m.put("ts", Json.iso(timestamp));
        return m;
    }

    @Override
    public String toString() {
        return "Event" + toMap();
    }

    /** {@link Event} 빌더. */
    public static final class Builder {
        private final String userId;
        private final String name;
        private final Map<String, Object> props = new LinkedHashMap<>();
        private String id;
        private String deviceId;
        private Instant timestamp;

        private Builder(String userId, String name) {
            if (userId == null || userId.isEmpty()) throw Check.invalid("Event: userId 가 필요합니다");
            if (name == null || name.isEmpty()) throw Check.invalid("Event: name 이 필요합니다");
            this.userId = userId;
            this.name = name;
        }

        /** 중복 제거용 ID(기본 UUID v4). 재전송할 때 같은 값을 쓰면 서버가 한 번만 센다. */
        public Builder id(String id) { this.id = id; return this; }
        public Builder deviceId(String deviceId) { this.deviceId = deviceId; return this; }
        public Builder prop(String key, Object value) { props.put(Check.notNull(key, "key"), value); return this; }
        public Builder props(Map<String, ?> props) { if (props != null) this.props.putAll(props); return this; }
        /** 발생 시각(기본 지금). */
        public Builder timestamp(Instant timestamp) { this.timestamp = timestamp; return this; }

        public Event build() {
            return new Event(this);
        }
    }
}
