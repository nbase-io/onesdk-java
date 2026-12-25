package im.onecloud.onesdk;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 큐에서 받은 메시지. */
public final class QueueMessage {
    private final String id;
    private final byte[] body;
    private final String contentType;
    private final String correlationId;
    private final Map<String, Object> headers;
    private final boolean redelivered;

    QueueMessage(String id, byte[] body, String contentType, String correlationId, Map<String, Object> headers,
                 boolean redelivered) {
        this.id = id;
        this.body = body;
        this.contentType = contentType;
        this.correlationId = correlationId;
        this.headers = headers;
        this.redelivered = redelivered;
    }

    /** 메시지 ID — 이미 처리한 메시지인지 확인할 때 쓴다. 다른 도구로 보낸 메시지에는 없을 수 있다(null). */
    public String getId() {
        return id;
    }

    public byte[] getBody() {
        return body;
    }

    /** 없으면 null. */
    public String getContentType() {
        return contentType;
    }

    /** 없으면 null. */
    public String getCorrelationId() {
        return correlationId;
    }

    /** 헤더(문자열 값은 {@code String}). 없으면 빈 맵. */
    public Map<String, Object> getHeaders() {
        return headers;
    }

    /** 전에 전달된 적이 있는 메시지인가. */
    public boolean isRedelivered() {
        return redelivered;
    }

    /** 본문을 UTF-8 문자열로. */
    public String text() {
        return new String(body, StandardCharsets.UTF_8);
    }

    /**
     * 본문 JSON(객체 → {@code Map}, 배열 → {@code List}, 정수 → {@code Long}, 실수 → {@code Double}).
     *
     * @throws IllegalArgumentException JSON 이 아닐 때
     */
    public Object json() {
        return Json.parse(text());
    }

    /**
     * 본문 JSON 객체.
     *
     * @throws IllegalArgumentException JSON 객체가 아닐 때
     */
    public Map<String, Object> jsonMap() {
        Object value = json();
        if (!(value instanceof Map)) throw new IllegalArgumentException("본문이 JSON 객체가 아닙니다");
        return Json.asMap(value);
    }
}
