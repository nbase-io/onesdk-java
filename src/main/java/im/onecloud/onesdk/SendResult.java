package im.onecloud.onesdk;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** {@code send} 결과: 발송 ID · 상태({@code queued} | {@code scheduled}) · 예상 수신자 수. */
public final class SendResult {
    private final String id;
    private final String status;
    private final Long estimate;
    private final Map<String, Object> raw;

    SendResult(Map<String, Object> raw) {
        this.raw = Collections.unmodifiableMap(new LinkedHashMap<>(raw));
        this.id = raw.get("id") == null ? null : String.valueOf(raw.get("id"));
        this.status = raw.get("status") == null ? null : String.valueOf(raw.get("status"));
        Object e = raw.get("estimate");
        this.estimate = e instanceof Number ? ((Number) e).longValue() : null;
    }

    /** 발송 ID({@code snd_…}). */
    public String getId() {
        return id;
    }

    /** {@code queued} 또는 {@code scheduled}. */
    public String getStatus() {
        return status;
    }

    /** 예상 수신자 수. 없으면 null. */
    public Long getEstimate() {
        return estimate;
    }

    /** 응답 JSON 전체. */
    public Map<String, Object> getRaw() {
        return raw;
    }

    @Override
    public String toString() {
        return "SendResult{id=" + id + ", status=" + status + ", estimate=" + estimate + "}";
    }
}
