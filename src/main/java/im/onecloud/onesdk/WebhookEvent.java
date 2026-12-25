package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 고객 웹훅 이벤트(서명 확인을 마친 것). {@code id} 로 중복을 걸러라(재시도 때 같은 id). */
public final class WebhookEvent {
    private final Map<String, Object> raw;

    WebhookEvent(Map<String, Object> raw) {
        this.raw = Collections.unmodifiableMap(new LinkedHashMap<>(raw));
    }

    /** 이벤트 ID({@code evt_…}). */
    public String getId() {
        return str("id");
    }

    /** {@code message.sent}, {@code message.failed}, {@code message.delivered}, {@code message.opened}, {@code message.clicked},
     * {@code message.converted}, {@code user.unsubscribed}, {@code journey.entered}, {@code journey.exited}. */
    public String getType() {
        return str("type");
    }

    /** ISO 8601 시각 문자열. */
    public String getCreatedAt() {
        return str("createdAt");
    }

    public String getAppId() {
        return str("appId");
    }

    /** {@code data} 객체(sendId · channel · deliveryId · userId …). */
    public Map<String, Object> getData() {
        return Json.asMap(raw.get("data"));
    }

    /** 본문 JSON 전체. */
    public Map<String, Object> getRaw() {
        return raw;
    }

    private String str(String key) {
        Object v = raw.get(key);
        return v == null ? null : String.valueOf(v);
    }

    @Override
    public String toString() {
        return "WebhookEvent{id=" + getId() + ", type=" + getType() + "}";
    }
}
