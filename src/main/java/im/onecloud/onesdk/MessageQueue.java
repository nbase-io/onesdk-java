package im.onecloud.onesdk;

/**
 * OneCloud 메시지 큐 접속 — 콘솔에서 만든 메시지 큐(RabbitMQ 엔진)에 붙어 보내고 받는다(스레드 안전).
 *
 * <pre>{@code
 * MessageQueue mq = MessageQueue.connect();              // 환경 변수 AMQP_URL
 * mq.send("orders", Map.of("id", "A-1"));                // 큐가 저장했다고 답할 때까지 기다린다
 * mq.consume("orders", m -> handle(m.jsonMap()));        // 끝나면 완료, 예외를 던지면 잠시 뒤 다시 받는다
 * Runtime.getRuntime().addShutdownHook(new Thread(mq::close));
 * }</pre>
 *
 * <ul>
 * <li>AMQP 드라이버 {@code com.rabbitmq:amqp-client} 는 선택 의존성이다 — 큐를 쓰는 앱만 추가한다</li>
 * <li>접속이 끊기면 스스로 다시 붙고 받던 큐를 이어서 받는다</li>
 * <li>전달은 "최소 한 번" 이다. 같은 메시지를 두 번 받아도 괜찮게 처리해야 한다</li>
 * <li>{@link #close()} 를 부를 때까지 접속 스레드가 JVM 을 살려 둔다</li>
 * </ul>
 */
public final class MessageQueue implements AutoCloseable {
    // 드라이버 타입을 이 클래스에 드러내지 않는다 — 드라이버가 없어도 driver_missing 을 던질 수 있게
    private final AmqpQueue amqp;

    private MessageQueue(AmqpQueue amqp) {
        this.amqp = amqp;
    }

    /** 환경 변수 {@code AMQP_URL} 로 접속한다. */
    public static MessageQueue connect() {
        return connect(null, null);
    }

    /** 환경 변수 {@code AMQP_URL} 로 접속한다. */
    public static MessageQueue connect(MessageQueueOptions options) {
        return connect(null, options);
    }

    public static MessageQueue connect(String url) {
        return connect(url, null);
    }

    /**
     * 접속한다. 처음 접속이 실패하면 바로 예외를 던진다.
     *
     * @param url     {@code amqp://} 또는 {@code amqps://} 주소. null 이면 환경 변수 {@code AMQP_URL}
     * @param options null 이면 기본값
     */
    public static MessageQueue connect(String url, MessageQueueOptions options) {
        String target = url != null ? url : System.getenv("AMQP_URL");
        if (target == null || target.isEmpty()) {
            throw MessageQueueException.invalid(
                    "접속 주소가 없습니다 — 환경 변수 AMQP_URL 에 ${{큐이름.AMQP_URL}} 을 넣거나 connect(url) 로 넘기세요");
        }
        if (!target.startsWith("amqp://") && !target.startsWith("amqps://")) {
            throw MessageQueueException.invalid("접속 주소는 amqp:// 또는 amqps:// 로 시작해야 합니다");
        }
        try {
            Class.forName("com.rabbitmq.client.ConnectionFactory", false, MessageQueue.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            throw new MessageQueueException(MessageQueueException.DRIVER_MISSING,
                    "메시지 큐를 쓰려면 com.rabbitmq:amqp-client 를 의존성에 추가하세요", e);
        }
        return new MessageQueue(AmqpQueue.connect(target, options != null ? options : new MessageQueueOptions()));
    }

    /** 큐가 없으면 만든다(quorum). 같은 설정으로 이미 있으면 그대로 둔다. */
    public void declare(String queue) {
        declare(queue, null);
    }

    /** 큐가 없으면 만든다. 같은 설정으로 이미 있으면 그대로 두고, 설정이 다르면 {@code queue_mismatch}. */
    public void declare(String queue, QueueDeclareOptions options) {
        amqp.declare(QueueCheck.queue(queue), (options != null ? options : new QueueDeclareOptions()).toArguments());
    }

    /** {@link #send(String, Object, QueueSendOptions)} 를 기본 설정으로. */
    public String send(String queue, Object body) {
        return send(queue, body, null);
    }

    /**
     * 메시지를 보내고 큐가 저장했다고 답할 때까지 기다린다.
     *
     * <p>큐가 없으면 {@code queue_not_found}. {@code not_confirmed} · {@code timeout} 은 저장됐을 수도 있으니,
     * 다시 보낼 때는 같은 메시지 ID 를 쓴다.
     *
     * @param body {@code byte[]} · 문자열은 그대로, 나머지(Map · List · 숫자 …)는 JSON 으로 보낸다
     * @return 메시지 ID
     */
    public String send(String queue, Object body, QueueSendOptions options) {
        return amqp.send(QueueCheck.queue(queue), body, options != null ? options : new QueueSendOptions());
    }

    /** {@link #consume(String, QueueHandler, QueueConsumeOptions)} 를 기본 설정으로(동시 10개). */
    public QueueConsumer consume(String queue, QueueHandler handler) {
        return consume(queue, handler, null);
    }

    /**
     * 큐를 읽는다(바로 돌아온다). 처리 함수가 끝나면 완료로 알리고, 예외를 던지면 잠시 뒤 큐에 되돌려 놓는다.
     * 처리 함수는 {@code prefetch} 개까지 여러 스레드에서 동시에 불린다.
     *
     * <p>실패가 처리 실패 허용 횟수를 넘으면 엔진이 큐에서 빼거나 {@code deadLetterQueue} 로 옮긴다.
     */
    public QueueConsumer consume(String queue, QueueHandler handler, QueueConsumeOptions options) {
        QueueCheck.queue(queue);
        if (handler == null) throw MessageQueueException.invalid("handler 가 필요합니다(null)");
        return amqp.consume(queue, handler, options != null ? options : new QueueConsumeOptions());
    }

    /**
     * 받기를 멈추고 처리 중인 메시지를 마친 뒤 접속을 끊는다. 처리 중인 함수가 끝날 때까지 {@link #send} 는 그대로 된다.
     * 처리 함수 안에서 부르지 마세요(자기를 기다리게 됩니다).
     */
    @Override
    public void close() {
        amqp.close();
    }

    /** {@link #close()} 를 불렀는가. */
    public boolean isClosed() {
        return amqp.isClosed();
    }
}
