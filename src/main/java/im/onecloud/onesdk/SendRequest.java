package im.onecloud.onesdk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@code POST /v1/messages} 본문(불변). {@link #builder(Target)} 로 만든다.
 *
 * <pre>{@code
 * SendRequest req = SendRequest.builder(Target.userIds("u1"))
 *     .name("12월 장바구니 쿠폰")
 *     .category(SendRequest.CATEGORY_MARKETING)
 *     .message(ChannelMessage.push("쿠폰 도착", "오늘까지"))
 *     .message(ChannelMessage.alimtalk("tpl_123").variable("coupon", "XMAS10"))
 *     .sendAt(Instant.parse("2026-12-18T01:00:00Z"))
 *     .build();
 * }</pre>
 */
public final class SendRequest implements JsonWritable {
    public static final String CATEGORY_MARKETING = "marketing";
    public static final String CATEGORY_TRANSACTIONAL = "transactional";
    public static final String STRATEGY_FALLBACK = "fallback";
    public static final String STRATEGY_ALL = "all";

    private final Map<String, Object> body;

    private SendRequest(Map<String, Object> body) {
        this.body = Collections.unmodifiableMap(body);
    }

    /** 대상이 정해진 빌더. */
    public static Builder builder(Target target) {
        return new Builder(target);
    }

    @Override
    public Map<String, Object> toMap() {
        return body;
    }

    @Override
    public String toString() {
        return "SendRequest" + body;
    }

    /** {@link SendRequest} 빌더(스레드 안전하지 않음). */
    public static final class Builder {
        private final Target target;
        private final List<ChannelMessage> messages = new ArrayList<>();
        private final List<String> labels = new ArrayList<>();
        private final Map<String, Object> schedule = new LinkedHashMap<>();
        private final Map<String, Object> policy = new LinkedHashMap<>();
        private final Map<String, Object> extra = new LinkedHashMap<>();
        private String name;
        private String category;
        private String strategy;
        private Integer throttlePerMinute;
        private Map<String, Object> conversion;

        private Builder(Target target) {
            this.target = Check.notNull(target, "target");
        }

        /** 콘솔 표시용 이름. */
        public Builder name(String name) { this.name = name; return this; }

        /** {@code marketing}(기본 — 동의 · 야간 · 광고 표기 규칙 적용) 또는 {@code transactional}. */
        public Builder category(String category) { this.category = category; return this; }

        /** 채널 메시지 추가. 순서가 우선순위. */
        public Builder message(ChannelMessage message) {
            messages.add(Check.notNull(message, "message"));
            return this;
        }

        public Builder messages(ChannelMessage... messages) {
            return messages(Arrays.asList(messages));
        }

        public Builder messages(Collection<? extends ChannelMessage> messages) {
            for (ChannelMessage m : messages) message(m);
            return this;
        }

        /** {@code fallback}(기본 — 수신자마다 첫 번째로 보낼 수 있는 채널) 또는 {@code all}. */
        public Builder strategy(String strategy) { this.strategy = strategy; return this; }

        /** 예약 발송 시각(고정). */
        public Builder sendAt(Instant sendAt) {
            return schedule(sendAt, "fixed");
        }

        /** 예약 발송. mode: {@code fixed}, {@code user_timezone}, {@code optimal}. */
        public Builder schedule(Instant sendAt, String mode) {
            schedule.clear();
            if (sendAt != null) schedule.put("sendAt", Json.iso(sendAt));
            if (mode != null) schedule.put("mode", mode);
            return this;
        }

        public Builder throttlePerMinute(int perMinute) { this.throttlePerMinute = perMinute; return this; }

        public Builder ignoreQuietHours(boolean value) { policy.put("ignoreQuietHours", value); return this; }

        public Builder ignoreFrequencyCap(boolean value) { policy.put("ignoreFrequencyCap", value); return this; }

        public Builder ttlSeconds(int seconds) { policy.put("ttlSeconds", seconds); return this; }

        /** 전환 측정 이벤트와 기간(시간). */
        public Builder conversion(Collection<String> events, int windowHours) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("events", new ArrayList<>(Check.notNull(events, "events")));
            c.put("windowHours", windowHours);
            this.conversion = c;
            return this;
        }

        public Builder label(String label) {
            labels.add(Check.notNull(label, "label"));
            return this;
        }

        public Builder labels(Collection<String> labels) {
            for (String l : labels) label(l);
            return this;
        }

        /** 아직 빌더 메서드가 없는 최상위 필드를 그대로 넣는다(JSON 키 이름). */
        public Builder set(String key, Object value) {
            extra.put(Check.notNull(key, "key"), value);
            return this;
        }

        public SendRequest build() {
            if (messages.isEmpty()) {
                throw Check.invalid("SendRequest: message 를 하나 이상 넣으세요");
            }
            Map<String, Object> m = new LinkedHashMap<>();
            if (name != null) m.put("name", name);
            if (category != null) m.put("category", category);
            m.put("target", target.toMap());
            List<Object> msgs = new ArrayList<>(messages.size());
            for (ChannelMessage cm : messages) msgs.add(cm.toMap());
            m.put("messages", msgs);
            if (strategy != null) m.put("strategy", strategy);
            if (!schedule.isEmpty()) m.put("schedule", new LinkedHashMap<>(schedule));
            if (throttlePerMinute != null) m.put("throttlePerMinute", throttlePerMinute);
            if (!policy.isEmpty()) m.put("policy", new LinkedHashMap<>(policy));
            if (conversion != null) m.put("conversion", conversion);
            if (!labels.isEmpty()) m.put("labels", new ArrayList<>(labels));
            m.putAll(extra);
            return new SendRequest(m);
        }
    }
}
