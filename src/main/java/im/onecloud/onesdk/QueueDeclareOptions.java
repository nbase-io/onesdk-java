package im.onecloud.onesdk;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** {@link MessageQueue#declare(String, QueueDeclareOptions)} 설정. */
public final class QueueDeclareOptions {
    /** 디스크에 쓰고 노드마다 복제(기본). */
    public static final String TYPE_QUORUM = "quorum";
    /** 복제하지 않음. */
    public static final String TYPE_CLASSIC = "classic";

    private String type = TYPE_QUORUM;
    private Long maxLength;
    private Long messageTtlMillis;
    private Long deliveryLimit;
    private String deadLetterQueue;

    /** {@link #TYPE_QUORUM}(기본) 또는 {@link #TYPE_CLASSIC}. */
    public QueueDeclareOptions type(String type) {
        if (!TYPE_QUORUM.equals(type) && !TYPE_CLASSIC.equals(type)) {
            throw MessageQueueException.invalid("type 은 quorum 또는 classic 이어야 합니다");
        }
        this.type = type;
        return this;
    }

    public QueueDeclareOptions maxLength(long maxLength) {
        this.maxLength = QueueCheck.range(maxLength, "maxLength", 1, 1L << 31);
        return this;
    }

    public QueueDeclareOptions messageTtl(Duration ttl) {
        this.messageTtlMillis = QueueCheck.millis(ttl, "messageTtl", 1, QueueCheck.MAX_UINT32);
        return this;
    }

    /** 처리 실패 허용 횟수(quorum 만, 엔진 기본 20). */
    public QueueDeclareOptions deliveryLimit(int limit) {
        this.deliveryLimit = QueueCheck.range(limit, "deliveryLimit", 1, 1_000_000);
        return this;
    }

    /** 큐에서 빠진 메시지를 옮길 큐. */
    public QueueDeclareOptions deadLetterQueue(String queue) {
        this.deadLetterQueue = QueueCheck.queue(queue);
        return this;
    }

    Map<String, Object> toArguments() {
        if (deliveryLimit != null && !TYPE_QUORUM.equals(type)) {
            throw MessageQueueException.invalid("deliveryLimit 은 quorum 큐에서만 쓸 수 있습니다");
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("x-queue-type", type);
        if (maxLength != null) args.put("x-max-length", maxLength);
        if (messageTtlMillis != null) args.put("x-message-ttl", messageTtlMillis);
        if (deliveryLimit != null) args.put("x-delivery-limit", deliveryLimit);
        if (deadLetterQueue != null) {
            args.put("x-dead-letter-exchange", "");
            args.put("x-dead-letter-routing-key", deadLetterQueue);
        }
        return args;
    }
}
