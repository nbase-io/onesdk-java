package im.onecloud.onesdk;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code GET /v1/stats} 조건(불변).
 *
 * <pre>{@code
 * StatsQuery.builder().from(Instant.parse("2026-12-01T00:00:00Z")).to(Instant.now()).interval("day").campaignId("cmp_1").build();
 * }</pre>
 */
public final class StatsQuery {
    private final Map<String, String> params;

    private StatsQuery(Map<String, String> params) {
        this.params = Collections.unmodifiableMap(params);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 쿼리 문자열 매개변수(JSON 키 이름). */
    public Map<String, String> toQuery() {
        return params;
    }

    /** {@link StatsQuery} 빌더. */
    public static final class Builder {
        private final Map<String, String> p = new LinkedHashMap<>();

        public Builder from(Instant from) { return put("from", from == null ? null : Json.iso(from)); }
        public Builder to(Instant to) { return put("to", to == null ? null : Json.iso(to)); }
        /** {@code hour} 또는 {@code day}. */
        public Builder interval(String interval) { return put("interval", interval); }
        public Builder campaignId(String campaignId) { return put("campaignId", campaignId); }
        public Builder channel(String channel) { return put("channel", channel); }

        private Builder put(String key, String value) {
            if (value == null) p.remove(key);
            else p.put(key, value);
            return this;
        }

        public StatsQuery build() {
            return new StatsQuery(new LinkedHashMap<>(p));
        }
    }
}
