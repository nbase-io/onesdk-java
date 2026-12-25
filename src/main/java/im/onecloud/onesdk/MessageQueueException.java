package im.onecloud.onesdk;

/**
 * 메시지 큐 오류(unchecked). {@link #getCode()} 로 구분한다. 문구에는 접속 주소 · 비밀번호를 넣지 않는다.
 */
public class MessageQueueException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    /** 주소가 없거나 입력이 잘못됨. */
    public static final String INVALID_REQUEST = "invalid_request";
    /** {@code com.rabbitmq:amqp-client} 가 클래스패스에 없음. */
    public static final String DRIVER_MISSING = "driver_missing";
    public static final String CONNECT_FAILED = "connect_failed";
    /** 사용자 이름 · 비밀번호 · 가상 호스트가 틀림. */
    public static final String UNAUTHORIZED = "unauthorized";
    public static final String QUEUE_NOT_FOUND = "queue_not_found";
    /** 같은 이름의 큐가 다른 설정으로 이미 있음. */
    public static final String QUEUE_MISMATCH = "queue_mismatch";
    /** 큐가 저장했다고 답하지 않음 — 저장됐을 수도 있다. */
    public static final String NOT_CONFIRMED = "not_confirmed";
    public static final String TIMEOUT = "timeout";
    public static final String CLOSED = "closed";

    private final String code;

    public MessageQueueException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public MessageQueueException(String code, String message) {
        this(code, message, null);
    }

    /** 오류 코드({@code queue_not_found}, {@code not_confirmed}, {@code timeout} …). */
    public String getCode() {
        return code;
    }

    static MessageQueueException invalid(String message) {
        return new MessageQueueException(INVALID_REQUEST, message);
    }
}
