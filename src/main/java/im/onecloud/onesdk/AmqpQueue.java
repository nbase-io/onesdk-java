package im.onecloud.onesdk;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.ChannelContinuationTimeoutException;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DefaultConsumer;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.LongString;
import com.rabbitmq.client.PossibleAuthenticationFailureException;
import com.rabbitmq.client.ShutdownSignalException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.net.ssl.SSLContext;

/** {@link MessageQueue} 의 실제 구현(내부용). 드라이버 타입을 쓰는 코드는 모두 여기에 둔다. */
final class AmqpQueue {
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    /** 저장 확인을 기다리는 메시지. */
    private static final class Pending {
        final String queue;
        final String messageId;
        final CompletableFuture<Void> done = new CompletableFuture<>();
        volatile boolean returned;

        Pending(String queue, String messageId) {
            this.queue = queue;
            this.messageId = messageId;
        }
    }

    /** 접속 하나와 보내는 채널. 끊기면 통째로 버리고 새로 만든다. */
    private static final class Session {
        final Connection connection;
        final Channel sender;
        final ConcurrentSkipListMap<Long, Pending> pending = new ConcurrentSkipListMap<>();

        Session(Connection connection, Channel sender) {
            this.connection = connection;
            this.sender = sender;
        }
    }

    private final ConnectionFactory factory;
    private final String name;
    private final int timeoutMillis;
    /** 엔진은 16 MiB 가 넘는 메시지를 받지 않고 보내던 채널을 닫는다 — 함께 보내던 메시지까지 실패하므로 보내기 전에 막는다. */
    private static final int MAX_BODY_BYTES = 16 * 1024 * 1024;

    private final long maxDelayMillis;
    private final Logger log;
    /** 처리 함수 · 다시 받기를 돌린다. 동시 처리 수는 prefetch 가 제한한다. */
    private final ExecutorService workers = Executors.newCachedThreadPool(
            r -> new Thread(r, "onesdk-queue-" + THREAD_SEQ.incrementAndGet()));
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();

    private final Object lock = new Object();
    private Session session; // lock 으로 보호
    private boolean reconnecting; // lock 으로 보호
    private int sending; // lock 으로 보호. 저장 확인을 기다리는 send 수
    /** close() 가 불림 — 새로 받지 않지만, 처리 중인 함수가 끝날 때까지 send 는 된다. */
    private volatile boolean closing;
    /** 처리 중이던 것까지 끝나 이제 끊는다. */
    private volatile boolean closed;

    private AmqpQueue(ConnectionFactory factory, MessageQueueOptions options) {
        this.factory = factory;
        this.name = options.name;
        this.timeoutMillis = options.timeoutMillis;
        this.maxDelayMillis = options.maxReconnectDelayMillis;
        this.log = options.logger;
    }

    static AmqpQueue connect(String url, MessageQueueOptions options) {
        ConnectionFactory factory = new ConnectionFactory();
        try {
            factory.setUri(url);
            if (url.startsWith("amqps://")) {
                // 드라이버 기본값은 서버 인증서를 확인하지 않는다
                factory.useSslProtocol(SSLContext.getDefault());
                factory.enableHostnameVerification();
            }
        } catch (java.net.URISyntaxException | GeneralSecurityException | RuntimeException e) {
            // 원래 예외의 문구에 주소(비밀번호)가 들어 있어 cause 로 넣지 않는다
            throw MessageQueueException.invalid("접속 주소의 형식이 올바르지 않습니다");
        }
        factory.setConnectionTimeout(options.timeoutMillis);
        factory.setHandshakeTimeout(options.timeoutMillis);
        factory.setChannelRpcTimeout(options.timeoutMillis);
        factory.setShutdownTimeout(options.timeoutMillis);
        // 다시 붙기 · 이어 받기는 여기서 직접 한다
        factory.setAutomaticRecoveryEnabled(false);
        Map<String, Object> props = new LinkedHashMap<>(factory.getClientProperties());
        props.put("product", "OneSDK Java");
        props.put("version", OneMessage.VERSION);
        factory.setClientProperties(props);

        AmqpQueue mq = new AmqpQueue(factory, options);
        mq.open();
        return mq;
    }

    boolean isClosed() {
        return closing;
    }

    void declare(String queue, Map<String, Object> arguments) {
        // 설정이 다르면 엔진이 채널을 닫으므로 보내는 채널과 따로 쓴다
        Channel channel = openChannel();
        try {
            channel.queueDeclare(queue, true, false, false, arguments);
        } catch (IOException | RuntimeException e) {
            throw mapError(e, queue);
        } finally {
            closeQuietly(channel);
        }
    }

    String send(String queue, Object body, QueueSendOptions options) {
        byte[] content;
        String contentType;
        if (body == null) {
            throw MessageQueueException.invalid("본문이 비어 있습니다");
        } else if (body instanceof byte[]) {
            content = (byte[]) body;
            contentType = "application/octet-stream";
        } else if (body instanceof CharSequence) {
            content = body.toString().getBytes(StandardCharsets.UTF_8);
            contentType = "text/plain";
        } else {
            try {
                content = Json.write(body).getBytes(StandardCharsets.UTF_8);
            } catch (RuntimeException | StackOverflowError e) {
                throw new MessageQueueException(MessageQueueException.INVALID_REQUEST,
                        "본문을 JSON 으로 바꿀 수 없습니다(순환 참조 · 지원하지 않는 타입 등)", e);
            }
            contentType = "application/json";
        }
        if (content.length > MAX_BODY_BYTES) {
            throw MessageQueueException.invalid("본문은 16 MiB 이하여야 합니다. 큰 파일은 버킷에 올리고 주소만 보내세요");
        }
        String messageId = options.messageId != null ? options.messageId : UUID.randomUUID().toString();
        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                .deliveryMode(2)
                .messageId(messageId)
                .timestamp(new Date())
                .contentType(options.contentType != null ? options.contentType : contentType)
                .correlationId(options.correlationId)
                .headers(options.headers == null ? null : new LinkedHashMap<>(options.headers))
                .expiration(options.ttlMillis == null ? null : String.valueOf(options.ttlMillis))
                .build();

        Session s = ready(true);
        try {
            publish(s, queue, messageId, props, content);
            return messageId;
        } finally {
            synchronized (lock) {
                sending--;
                lock.notifyAll();
            }
        }
    }

    /** 보내고 저장 확인을 기다린다. */
    private void publish(Session s, String queue, String messageId, AMQP.BasicProperties props, byte[] content) {
        Pending p = new Pending(queue, messageId);
        long seq;
        synchronized (s.sender) { // 순번과 보내는 순서를 맞춘다
            seq = s.sender.getNextPublishSeqNo();
            s.pending.put(seq, p);
            try {
                s.sender.basicPublish("", queue, true, props, content);
            } catch (IOException | RuntimeException e) {
                s.pending.remove(seq);
                throw notConfirmed(e);
            }
        }
        try {
            p.done.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw (MessageQueueException) e.getCause();
        } catch (TimeoutException e) {
            s.pending.remove(seq);
            throw new MessageQueueException(MessageQueueException.TIMEOUT, timeoutMillis + "ms 안에 저장 확인을 받지 못했습니다");
        } catch (InterruptedException e) {
            s.pending.remove(seq);
            throw interrupted(e);
        }
    }

    QueueConsumer consume(String queue, QueueHandler handler, QueueConsumeOptions options) {
        Subscription sub = new Subscription(queue, handler, options);
        // 먼저 넣어 둔다 — 받기 시작하자마자 끊겨도 다시 붙을 때 이어 받는다
        subscriptions.add(sub);
        try {
            subscribe(sub);
        } catch (RuntimeException e) {
            sub.markStopped();
            subscriptions.remove(sub);
            throw e;
        }
        return () -> stop(sub);
    }

    void close() {
        synchronized (lock) {
            if (closing) return;
            closing = true;
            lock.notifyAll();
        }
        List<CompletableFuture<Void>> stops = new ArrayList<>();
        for (Subscription sub : subscriptions) stops.add(CompletableFuture.runAsync(() -> stop(sub), workers));
        try {
            CompletableFuture.allOf(stops.toArray(new CompletableFuture<?>[0])).get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // 더 기다리지 않는다 — 못 마친 메시지는 엔진이 큐에 되돌려 놓는다
        } catch (ExecutionException e) {
            log.log(Level.WARNING, "onesdk: 큐 받기를 멈추는 중 오류", e.getCause());
        }
        Session s;
        synchronized (lock) {
            closed = true;
            lock.notifyAll();
            long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
            try {
                for (long left = timeoutMillis; sending > 0 && left > 0; left = millisUntil(end)) lock.wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            s = session;
            session = null;
        }
        if (s != null) closeQuietly(s.connection);
        workers.shutdown();
    }

    // ───────────────────────── 접속 ─────────────────────────

    private void open() {
        Connection connection;
        try {
            connection = factory.newConnection(name);
        } catch (IOException | TimeoutException | RuntimeException e) {
            throw mapError(e, null);
        }
        Session s;
        try {
            Channel sender = connection.createChannel();
            if (sender == null) throw new IOException("채널을 더 열 수 없습니다");
            s = new Session(connection, sender);
            // 받을 큐가 없는 메시지는 저장 확인보다 먼저 되돌아온다
            sender.addReturnListener((replyCode, replyText, exchange, routingKey, props, body) -> {
                for (Pending p : s.pending.values()) {
                    if (!p.returned && p.messageId.equals(props.getMessageId()) && p.queue.equals(routingKey)) {
                        p.returned = true;
                        return;
                    }
                }
            });
            sender.addConfirmListener(
                    (tag, multiple) -> settle(s, tag, multiple, true),
                    (tag, multiple) -> settle(s, tag, multiple, false));
            sender.confirmSelect();
            sender.addShutdownListener(cause -> {
                settle(s, Long.MAX_VALUE, true, false);
                // 보내는 채널만 닫힌 경우(드묾)에도 접속을 새로 연다
                if (!cause.isHardError()) run(() -> closeQuietly(connection));
            });
        } catch (IOException | RuntimeException e) {
            closeQuietly(connection);
            throw mapError(e, null);
        }
        synchronized (lock) {
            if (!closed) {
                session = s;
                lock.notifyAll();
            }
        }
        if (closed) closeQuietly(connection);
        else connection.addShutdownListener(cause -> lost(s)); // 이미 끊겼으면 바로 불린다
    }

    private void settle(Session s, long tag, boolean multiple, boolean ok) {
        if (!multiple) {
            settle(s.pending.remove(tag), ok);
            return;
        }
        for (Map.Entry<Long, Pending> e = s.pending.firstEntry(); e != null && e.getKey() <= tag; e = s.pending.firstEntry()) {
            settle(s.pending.remove(e.getKey()), ok);
        }
    }

    private void settle(Pending p, boolean ok) {
        if (p == null) return;
        if (p.returned) p.done.completeExceptionally(notFound(p.queue, null));
        else if (ok) p.done.complete(null);
        else p.done.completeExceptionally(notConfirmed(null));
    }

    private void lost(Session s) {
        synchronized (lock) {
            if (session != s) return;
            session = null;
            if (closed || reconnecting) return;
            reconnecting = true;
        }
        // 채널이 닫혔다는 알림보다 먼저 불릴 수 있다 — 옛 채널을 비워야 다시 붙은 뒤 이어 받는다
        for (Subscription sub : subscriptions) {
            Receiver r = sub.receiver.get();
            if (r != null && r.getChannel().getConnection() == s.connection) sub.receiver.compareAndSet(r, null);
        }
        log.warning("onesdk: 메시지 큐 접속이 끊겨 다시 연결합니다");
        new Thread(this::reconnect, "onesdk-queue-reconnect-" + THREAD_SEQ.incrementAndGet()).start();
    }

    /** 붙을 때까지 간격을 늘려 가며 다시 시도한다(0.5초 → 상한). */
    private void reconnect() {
        for (int attempt = 0; ; attempt++) {
            synchronized (lock) {
                if (closed || session != null) {
                    reconnecting = false;
                    break;
                }
            }
            try {
                open();
            } catch (MessageQueueException e) {
                long delay = (long) (backoff(attempt) * (0.8 + ThreadLocalRandom.current().nextDouble() * 0.4));
                log.warning("onesdk: 메시지 큐에 다시 연결하지 못했습니다(" + e.getCode() + "). " + delay + "ms 뒤 다시 시도합니다");
                long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay);
                synchronized (lock) {
                    try {
                        for (long left = delay; left > 0 && !closed; left = millisUntil(end)) lock.wait(left);
                    } catch (InterruptedException ignored) {
                        // 이 스레드는 밖에 드러나지 않는다 — 바로 다시 시도한다
                    }
                }
            }
        }
        for (Subscription sub : subscriptions) run(() -> resubscribe(sub));
    }

    /**
     * 접속돼 있거나, 제한 시간 안에 다시 붙을 때까지 기다린다.
     *
     * @param forSend 참이면 close() 가 처리 중인 함수를 기다리는 동안에도 되고, {@link #sending} 을 하나 올린다
     */
    private Session ready(boolean forSend) {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        synchronized (lock) {
            while (true) {
                if (closed || (closing && !forSend)) {
                    throw new MessageQueueException(MessageQueueException.CLOSED, "이미 닫은 접속입니다");
                }
                if (session != null) {
                    if (forSend) sending++;
                    return session;
                }
                long left = millisUntil(end);
                if (left <= 0) {
                    throw new MessageQueueException(MessageQueueException.TIMEOUT,
                            timeoutMillis + "ms 안에 메시지 큐에 다시 붙지 못했습니다");
                }
                try {
                    lock.wait(left);
                } catch (InterruptedException e) {
                    throw interrupted(e);
                }
            }
        }
    }

    private Channel openChannel() {
        Session s = ready(false);
        try {
            Channel channel = s.connection.createChannel();
            if (channel == null) throw new IOException("채널을 더 열 수 없습니다");
            return channel;
        } catch (IOException | RuntimeException e) {
            throw mapError(e, null);
        }
    }

    // ───────────────────────── 받기 ─────────────────────────

    private static final class Subscription {
        final String queue;
        final QueueHandler handler;
        final int prefetch;
        final long retryDelayMillis;
        /** 받기 시작 · 멈추기를 한 번에 하나씩만. */
        final Object switching = new Object();
        final AtomicReference<Receiver> receiver = new AtomicReference<>();
        private boolean stopped; // this 로 보호
        private int inFlight; // this 로 보호

        Subscription(String queue, QueueHandler handler, QueueConsumeOptions options) {
            this.queue = queue;
            this.handler = handler;
            this.prefetch = options.prefetch;
            this.retryDelayMillis = options.retryDelayMillis;
        }

        synchronized boolean isStopped() {
            return stopped;
        }

        /** 기다리는 중인 재시도 대기도 바로 끝낸다. */
        synchronized void markStopped() {
            stopped = true;
            notifyAll();
        }

        synchronized void begin() {
            inFlight++;
        }

        synchronized void end() {
            inFlight--;
            notifyAll();
        }

        synchronized void awaitIdle() throws InterruptedException {
            while (inFlight > 0) wait();
        }

        /** 멈추면 일찍 끝나는 대기. */
        synchronized void pause(long millis) {
            long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            try {
                for (long left = millis; left > 0 && !stopped; left = millisUntil(end)) wait(left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final class Receiver extends DefaultConsumer {
        final Subscription sub;
        /** 받기가 끝나 더 올 메시지가 없다. */
        final CountDownLatch drained = new CountDownLatch(1);

        Receiver(Channel channel, Subscription sub) {
            super(channel);
            this.sub = sub;
        }

        @Override
        public void handleDelivery(String tag, Envelope envelope, AMQP.BasicProperties props, byte[] body) {
            sub.begin();
            try {
                workers.execute(() -> {
                    try {
                        process(sub, getChannel(), envelope, props, body);
                    } finally {
                        sub.end();
                    }
                });
            } catch (RejectedExecutionException | OutOfMemoryError e) {
                sub.end();
                closeQuietly(getChannel()); // 못 맡은 메시지는 엔진이 되돌려 놓는다
            }
        }

        @Override
        public void handleCancelOk(String tag) {
            drained.countDown();
        }

        /** 큐가 지워지는 등 엔진이 받기를 끊음 — 채널을 닫고 다시 받는다. */
        @Override
        public void handleCancel(String tag) {
            drained.countDown();
            run(() -> closeQuietly(getChannel()));
        }

        @Override
        public void handleShutdownSignal(String tag, ShutdownSignalException sig) {
            drained.countDown();
        }
    }

    private void subscribe(Subscription sub) {
        synchronized (sub.switching) {
            if (sub.isStopped() || sub.receiver.get() != null) return;
            Channel channel = openChannel();
            Receiver receiver = new Receiver(channel, sub);
            try {
                channel.basicQos(sub.prefetch);
                channel.basicConsume(sub.queue, false, receiver);
            } catch (IOException | RuntimeException e) {
                closeQuietly(channel);
                throw mapError(e, sub.queue);
            }
            sub.receiver.set(receiver);
            channel.addShutdownListener(cause -> { // 이미 닫혔으면 바로 불린다
                if (sub.receiver.compareAndSet(receiver, null)) run(() -> resubscribe(sub));
            });
        }
    }

    private void resubscribe(Subscription sub) {
        for (int attempt = 0; !sub.isStopped() && !closing && sub.receiver.get() == null; attempt++) {
            synchronized (lock) {
                if (session == null || !session.connection.isOpen()) return; // 다시 붙으면 새로 불린다
            }
            try {
                subscribe(sub);
                return;
            } catch (MessageQueueException e) {
                if (sub.isStopped() || closing) return;
                long delay = backoff(attempt);
                log.warning("onesdk: 큐 " + sub.queue + " 를 다시 받지 못했습니다(" + e.getCode() + "). " + delay
                        + "ms 뒤 다시 시도합니다");
                sub.pause(delay);
            }
        }
    }

    private void process(Subscription sub, Channel channel, Envelope envelope, AMQP.BasicProperties props, byte[] body) {
        boolean ok = true;
        try {
            sub.handler.handle(new QueueMessage(props.getMessageId(), body, props.getContentType(),
                    props.getCorrelationId(), headers(props.getHeaders()), envelope.isRedeliver()));
        } catch (Throwable e) {
            ok = false;
            log.log(Level.SEVERE, "onesdk: 큐 " + sub.queue + " 의 메시지를 처리하지 못했습니다", e);
            // 바로 되돌리면 곧바로 다시 와서 허용 횟수를 순식간에 다 쓴다
            sub.pause(sub.retryDelayMillis);
        }
        try {
            // 채널이 닫혔으면 엔진이 이미 메시지를 큐에 되돌려 놓았다
            if (ok) channel.basicAck(envelope.getDeliveryTag(), false);
            // nack 으로 되돌리면 엔진(4.3+)이 실패로 세지 않아 끝없이 다시 온다 — reject 만 허용 횟수에 들어간다
            else channel.basicReject(envelope.getDeliveryTag(), true);
        } catch (IOException | RuntimeException e) {
            log.warning("onesdk: 큐 " + sub.queue + " 의 처리 결과를 알리지 못했습니다 — 같은 메시지가 다시 올 수 있습니다");
        }
    }

    private void stop(Subscription sub) {
        sub.markStopped();
        synchronized (sub.switching) {
            Receiver receiver = sub.receiver.getAndSet(null);
            try {
                if (receiver != null) {
                    try {
                        receiver.getChannel().basicCancel(receiver.getConsumerTag());
                        // 취소 응답보다 먼저 온 메시지까지 처리를 시작하게 둔다
                        receiver.drained.await(timeoutMillis, TimeUnit.MILLISECONDS);
                    } catch (IOException | RuntimeException ignored) {
                        // 이미 닫힌 채널 — 처리 중인 것만 기다린다
                    }
                }
                sub.awaitIdle();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt(); // 더 기다리지 않는다
            }
            // 채널을 닫으면 앞서 보낸 완료 알림까지 엔진에 닿은 뒤 끝난다
            if (receiver != null) closeQuietly(receiver.getChannel());
        }
        subscriptions.remove(sub);
    }

    // ───────────────────────── 도우미 ─────────────────────────

    private void run(Runnable task) {
        try {
            workers.execute(task);
        } catch (RejectedExecutionException ignored) {
            // 막 닫힌 뒤 — close() 가 접속까지 정리한다
        }
    }

    private long backoff(int attempt) {
        return Math.min(maxDelayMillis, 500L << Math.min(attempt, 10));
    }

    private static long millisUntil(long endNanos) {
        long left = endNanos - System.nanoTime();
        return left <= 0 ? 0 : Math.max(1, TimeUnit.NANOSECONDS.toMillis(left));
    }

    private static void closeQuietly(Channel channel) {
        try {
            channel.close();
        } catch (IOException | TimeoutException | RuntimeException ignored) {
            // 이미 닫힘
        }
    }

    private void closeQuietly(Connection connection) {
        try {
            connection.close(timeoutMillis);
        } catch (IOException | RuntimeException ignored) {
            // 이미 끊김
        }
    }

    /** 드라이버의 긴 문자열을 {@code String} 으로 바꾼다. */
    private static Map<String, Object> headers(Map<String, Object> raw) {
        if (raw == null) return Collections.emptyMap();
        Map<String, Object> out = new LinkedHashMap<>();
        raw.forEach((k, v) -> out.put(k, plain(v)));
        return out;
    }

    private static Object plain(Object v) {
        if (v instanceof LongString) return v.toString();
        if (v instanceof Map) {
            Map<String, Object> out = new LinkedHashMap<>();
            ((Map<?, ?>) v).forEach((k, item) -> out.put(String.valueOf(k), plain(item)));
            return out;
        }
        if (v instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object item : (List<?>) v) out.add(plain(item));
            return out;
        }
        return v;
    }

    private static MessageQueueException notConfirmed(Throwable cause) {
        return new MessageQueueException(MessageQueueException.NOT_CONFIRMED, "큐가 메시지를 저장했는지 확인하지 못했습니다", cause);
    }

    private static MessageQueueException notFound(String queue, Throwable cause) {
        return new MessageQueueException(MessageQueueException.QUEUE_NOT_FOUND,
                "큐를 찾을 수 없습니다: " + queue + " — 콘솔에서 만들거나 declare() 로 먼저 만드세요", cause);
    }

    private static MessageQueueException interrupted(InterruptedException e) {
        Thread.currentThread().interrupt();
        return new MessageQueueException(MessageQueueException.TIMEOUT, "메시지 큐를 기다리다 스레드가 중단되었습니다", e);
    }

    private static MessageQueueException mapError(Throwable e, String queue) {
        int code = 0;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof MessageQueueException) return (MessageQueueException) t;
            if (t instanceof PossibleAuthenticationFailureException) code = 403;
            if (t instanceof ChannelContinuationTimeoutException) {
                return new MessageQueueException(MessageQueueException.TIMEOUT, "메시지 큐가 제한 시간 안에 답하지 않았습니다", e);
            }
            if (t instanceof ShutdownSignalException) {
                Object reason = ((ShutdownSignalException) t).getReason();
                if (reason instanceof AMQP.Channel.Close) code = ((AMQP.Channel.Close) reason).getReplyCode();
                else if (reason instanceof AMQP.Connection.Close) code = ((AMQP.Connection.Close) reason).getReplyCode();
            }
        }
        if (code == AMQP.NOT_FOUND) return notFound(queue, e);
        if (code == AMQP.PRECONDITION_FAILED) {
            return new MessageQueueException(MessageQueueException.QUEUE_MISMATCH,
                    "큐 " + queue + " 가 다른 설정으로 이미 있습니다", e);
        }
        // 530: 가상 호스트가 없거나 들어갈 권한이 없음
        if (code == AMQP.ACCESS_REFUSED || code == AMQP.NOT_ALLOWED) {
            return new MessageQueueException(MessageQueueException.UNAUTHORIZED,
                    "메시지 큐의 사용자 이름 · 비밀번호 · 가상 호스트를 확인하세요", e);
        }
        return new MessageQueueException(MessageQueueException.CONNECT_FAILED,
                "메시지 큐에 접속하지 못했습니다 — 같은 프로젝트에서 실행 중인지, 큐가 켜져 있는지 확인하세요", e);
    }
}
