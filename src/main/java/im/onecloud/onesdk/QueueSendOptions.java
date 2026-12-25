package im.onecloud.onesdk;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** {@link MessageQueue#send(String, Object, QueueSendOptions)} 설정. */
public final class QueueSendOptions {
    String messageId;
    String correlationId;
    String contentType;
    Map<String, Object> headers;
    Long ttlMillis;

    /** 메시지 ID(없으면 UUID 를 만든다). 받는 쪽에서 중복을 거를 때 쓴다. */
    public QueueSendOptions messageId(String messageId) {
        if (messageId != null && messageId.isEmpty()) throw MessageQueueException.invalid("messageId 가 비어 있습니다");
        this.messageId = QueueCheck.shortText(messageId, "messageId");
        return this;
    }

    public QueueSendOptions correlationId(String correlationId) {
        this.correlationId = QueueCheck.shortText(correlationId, "correlationId");
        return this;
    }

    /** 기본은 객체 {@code application/json}, 문자열 {@code text/plain}, 바이트 {@code application/octet-stream}. */
    public QueueSendOptions contentType(String contentType) {
        this.contentType = QueueCheck.shortText(contentType, "contentType");
        return this;
    }

    /** 헤더 하나를 더한다. 값은 문자열 · 정수 · 실수 · boolean. */
    public QueueSendOptions header(String name, Object value) {
        if (name == null || name.isEmpty()) throw MessageQueueException.invalid("헤더 이름이 필요합니다");
        QueueCheck.shortText(name, "헤더 이름");
        if (!(value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Long
                || value instanceof Short || value instanceof Byte || value instanceof Double || value instanceof Float)) {
            throw MessageQueueException.invalid("헤더 값은 문자열 · 정수 · 실수 · boolean 이어야 합니다: " + name);
        }
        if (headers == null) headers = new LinkedHashMap<>();
        headers.put(name, value);
        return this;
    }

    /** 이 시간 안에 처리되지 않으면 큐에서 빠진다. */
    public QueueSendOptions ttl(Duration ttl) {
        this.ttlMillis = QueueCheck.millis(ttl, "ttl", 0, QueueCheck.MAX_UINT32);
        return this;
    }
}
