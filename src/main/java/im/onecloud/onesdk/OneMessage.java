package im.onecloud.onesdk;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * OneMessage 서버 API 클라이언트(스레드 안전 — 앱에서 하나만 만들어 함께 쓰세요. 예: Spring 빈).
 *
 * <pre>{@code
 * try (OneMessage client = OneMessage.builder("omk_srv_…").build()) {
 *     client.send(SendRequest.builder(Target.userIds("u1"))
 *         .message(ChannelMessage.push("주문 완료", "곧 출발해요")).build());
 *     client.track(Event.of("u1", "order_completed", Map.of("revenue", 39000)));
 * }
 * }</pre>
 *
 * <p>{@link #track} · {@link #upsertUser} 는 메모리 큐에 쌓였다가 {@code batchSize} 개가 되거나
 * {@code flushInterval} 마다 {@code POST /v1/track} 한 번으로 보낸다.
 * <b>프로세스를 끝내기 전에 반드시 {@link #close()} 를 불러</b> 남은 이벤트를 보내세요.
 */
public final class OneMessage implements AutoCloseable {
    /** SDK 버전. */
    public static final String VERSION = "1.0.0";
    /** 기본 API 주소. */
    public static final String DEFAULT_ENDPOINT = "https://msg.onecloud.im";
    static final String USER_AGENT = "onesdk-java/" + VERSION + " (Java " + System.getProperty("java.version")
            + "; " + System.getProperty("os.name", "unknown") + ")";
    private static final int MAX_BATCH_SIZE = 1000;
    private static final AtomicInteger THREAD_SEQ = new AtomicInteger();

    private final String serverKey;
    private final String endpoint;
    private final Duration timeout;
    private final int maxRetries;
    private final Duration flushInterval;
    private final int batchSize;
    private final HttpClient http;
    private final Logger log;
    private final RetryPolicy retry;

    private final Object queueLock = new Object();
    private final ReentrantLock flushLock = new ReentrantLock();
    private List<Map<String, Object>> events = new ArrayList<>();
    private List<Map<String, Object>> users = new ArrayList<>();
    private ScheduledThreadPoolExecutor scheduler; // queueLock 으로 보호, 처음 track 때 만든다
    private volatile boolean closed;

    private OneMessage(Builder b) {
        this.serverKey = b.serverKey;
        this.endpoint = b.endpoint;
        this.timeout = b.timeout;
        this.maxRetries = b.maxRetries;
        this.flushInterval = b.flushInterval;
        this.batchSize = b.batchSize;
        this.http = b.httpClient != null ? b.httpClient
                : HttpClient.newBuilder().connectTimeout(b.timeout).build();
        this.log = b.logger != null ? b.logger : Logger.getLogger("im.onecloud.onesdk");
        this.retry = new RetryPolicy(b.retryBase, b.retryMax);
    }

    /** 서버 키(콘솔 > 연동의 {@code omk_srv_…})로 빌더를 만든다. */
    public static Builder builder(String serverKey) {
        return new Builder(serverKey);
    }

    /** API 주소. */
    public String getEndpoint() {
        return endpoint;
    }

    @Override
    public String toString() {
        return "OneMessage{endpoint=" + endpoint + "}"; // 키는 표시하지 않는다
    }

    // ───────────────────────── 발송 ─────────────────────────

    /** {@code POST /v1/messages}. Idempotency-Key 는 SDK 가 UUID v4 로 만들어 재시도 내내 같은 값을 쓴다. */
    public SendResult send(SendRequest request) {
        return await(sendAsync(request, null));
    }

    /** {@code POST /v1/messages} — 직접 정한 Idempotency-Key(≤255자, 30일 동안 같은 키 + 같은 본문은 첫 응답을 돌려줌). */
    public SendResult send(SendRequest request, String idempotencyKey) {
        return await(sendAsync(request, idempotencyKey));
    }

    /** {@link #send(SendRequest)} 의 비동기판. */
    public CompletableFuture<SendResult> sendAsync(SendRequest request) {
        return sendAsync(request, null);
    }

    /** {@link #send(SendRequest, String)} 의 비동기판. */
    public CompletableFuture<SendResult> sendAsync(SendRequest request, String idempotencyKey) {
        Check.notNull(request, "request");
        String key = idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString();
        return requestAsync("POST", "/v1/messages", null, request.toMap(), key)
                .thenApply(body -> new SendResult(Json.asMap(body)));
    }

    /** {@code GET /v1/messages/{id}} — 발송 상태 · 집계. */
    public Map<String, Object> getMessage(String messageId) {
        return call("GET", "/v1/messages/" + seg(messageId), null, null, null);
    }

    /** {@code DELETE /v1/messages/{id}} — 발송 취소(끝난 발송은 409). */
    public Map<String, Object> cancelMessage(String messageId) {
        return call("DELETE", "/v1/messages/" + seg(messageId), null, null, null);
    }

    // ───────────────────────── 이벤트 · 사용자(큐) ─────────────────────────

    /** 서버 이벤트를 큐에 넣는다. */
    public void track(Event event) {
        enqueue(Check.notNull(event, "event").toMap(), false);
    }

    public void track(String userId, String name) {
        track(Event.of(userId, name));
    }

    public void track(String userId, String name, Map<String, ?> props) {
        track(Event.of(userId, name, props));
    }

    /** 사용자 프로필 · 태그 · 동의를 큐에 넣는다. */
    public void upsertUser(User user) {
        enqueue(Check.notNull(user, "user").toMap(), true);
    }

    /** {@code GET /v1/users/{userId}}. */
    public Map<String, Object> getUser(String userId) {
        return call("GET", "/v1/users/" + seg(userId), null, null, null);
    }

    /** {@code DELETE /v1/users/{userId}} — 개인정보 삭제(사용자 · 기기 · 여정 진행 · 이벤트). */
    public Map<String, Object> deleteUser(String userId) {
        return call("DELETE", "/v1/users/" + seg(userId), null, null, null);
    }

    // ───────────────────────── 트리거 ─────────────────────────

    /** {@code POST /v1/campaigns/{id}/trigger} — 콘솔의 triggered 캠페인으로 발송(≤10,000명). */
    public Map<String, Object> triggerCampaign(String campaignId, Collection<Recipient> recipients) {
        return triggerCampaign(campaignId, recipients, null);
    }

    public Map<String, Object> triggerCampaign(String campaignId, Collection<Recipient> recipients, String idempotencyKey) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("recipients", toMaps(recipients));
        return call("POST", "/v1/campaigns/" + seg(campaignId) + "/trigger", null, body,
                idempotencyKey != null ? idempotencyKey : UUID.randomUUID().toString());
    }

    /** {@code POST /v1/journeys/{id}/trigger}. */
    public Map<String, Object> triggerJourney(String journeyId, Collection<JourneyUser> users) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("users", toMaps(users));
        return call("POST", "/v1/journeys/" + seg(journeyId) + "/trigger", null, body, null);
    }

    /** 사용자 ID 만으로 여정 트리거. */
    public Map<String, Object> triggerJourney(String journeyId, String... userIds) {
        List<JourneyUser> list = new ArrayList<>();
        for (String id : userIds) list.add(JourneyUser.of(id));
        return triggerJourney(journeyId, list);
    }

    // ───────────────────────── 카탈로그 ─────────────────────────

    /** {@code PUT /v1/catalog/products}(≤1,000개) → {@code {"upserted", "priceDrops", "restocks"}}. */
    public Map<String, Object> upsertProducts(Collection<Product> products) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("products", toMaps(products));
        return call("PUT", "/v1/catalog/products", null, body, null);
    }

    public Map<String, Object> upsertProducts(Product... products) {
        return upsertProducts(Arrays.asList(products));
    }

    /** {@code DELETE /v1/catalog/products/{productId}}. */
    public Map<String, Object> deleteProduct(String productId) {
        return call("DELETE", "/v1/catalog/products/" + seg(productId), null, null, null);
    }

    // ───────────────────────── 기타 ─────────────────────────

    /** {@code GET /v1/templates} → {@code {"items": [...]}}. */
    public Map<String, Object> listTemplates() {
        return listTemplates(null);
    }

    /** {@code GET /v1/templates?channel=}. */
    public Map<String, Object> listTemplates(String channel) {
        return call("GET", "/v1/templates", query("channel", channel), null, null);
    }

    /** {@code POST /v1/unsubscribes} — 수신 거부 추가. */
    public Map<String, Object> addUnsubscribe(String channel, String address) {
        return call("POST", "/v1/unsubscribes", null, unsubscribeBody(channel, address), null);
    }

    /** {@code DELETE /v1/unsubscribes} — 수신 거부 해제. */
    public Map<String, Object> removeUnsubscribe(String channel, String address) {
        return call("DELETE", "/v1/unsubscribes", null, unsubscribeBody(channel, address), null);
    }

    public Map<String, Object> listUnsubscribes() {
        return listUnsubscribes(null, null, null);
    }

    public Map<String, Object> listUnsubscribes(String channel) {
        return listUnsubscribes(channel, null, null);
    }

    /** {@code GET /v1/unsubscribes} → {@code {"items": [...], "nextCursor"}}. limit 기본 50, 최대 200. */
    public Map<String, Object> listUnsubscribes(String channel, String cursor, Integer limit) {
        Map<String, String> q = query("channel", channel);
        if (cursor != null) q.put("cursor", cursor);
        if (limit != null) q.put("limit", String.valueOf(limit));
        return call("GET", "/v1/unsubscribes", q, null, null);
    }

    /** {@code GET /v1/stats} → {@code {"series": [...], "totals": {...}}}. */
    public Map<String, Object> getStats(StatsQuery query) {
        return call("GET", "/v1/stats", query == null ? null : new LinkedHashMap<>(query.toQuery()), null, null);
    }

    /**
     * {@code GET /v1/balance} — 이번 달 유료 발송 사용량(USD) · 월 한도 · 하루 한도 · 지금 유료 채널로 보낼 수 있는지 ·
     * 워크스페이스 크레딧.
     */
    public Balance getBalance() {
        return new Balance(call("GET", "/v1/balance", null, null, null));
    }

    /** {@link Webhooks#verify(String, String, String)} 와 같다. */
    public static WebhookEvent verifyWebhook(String rawBody, String signatureHeader, String secret) {
        return Webhooks.verify(rawBody, signatureHeader, secret);
    }

    /** {@link Webhooks#verify(String, String, String, long, Instant)} 와 같다. */
    public static WebhookEvent verifyWebhook(String rawBody, String signatureHeader, String secret, long toleranceSec, Instant now) {
        return Webhooks.verify(rawBody, signatureHeader, secret, toleranceSec, now);
    }

    // ───────────────────────── 큐 비우기 · 종료 ─────────────────────────

    /** 큐에 쌓인 이벤트 · 사용자를 지금 보낸다(호출한 스레드에서). 실패한 배치가 있으면 마지막 예외를 던진다. */
    public void flush() {
        flushQueue(true);
    }

    /** 백그라운드 비우기를 멈추고 남은 큐를 보낸다. 여러 번 불러도 안전하다. */
    @Override
    public void close() {
        ScheduledThreadPoolExecutor s;
        synchronized (queueLock) {
            if (closed) return;
            closed = true;
            s = scheduler;
            scheduler = null;
        }
        if (s != null) s.shutdown();
        flushQueue(true);
    }

    public boolean isClosed() {
        return closed;
    }

    // ───────────────────────── 내부: 큐 ─────────────────────────

    private void enqueue(Map<String, Object> item, boolean isUser) {
        boolean full;
        ScheduledThreadPoolExecutor s;
        synchronized (queueLock) {
            if (closed) throw new OneMessageException("닫힌 OneMessage 클라이언트입니다(close() 뒤에는 쓸 수 없음)", 0, "closed");
            (isUser ? users : events).add(item);
            full = events.size() >= batchSize || users.size() >= batchSize;
            s = ensureScheduler();
        }
        if (full) {
            try {
                s.execute(this::backgroundFlush);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // 막 닫히는 중 — close() 가 남은 큐를 보낸다
            }
        }
    }

    private ScheduledThreadPoolExecutor ensureScheduler() {
        if (scheduler == null) {
            ScheduledThreadPoolExecutor s = new ScheduledThreadPoolExecutor(1, r -> {
                Thread t = new Thread(r, "onesdk-flush-" + THREAD_SEQ.incrementAndGet());
                t.setDaemon(true); // 프로세스 종료를 막지 않는다
                return t;
            });
            s.setRemoveOnCancelPolicy(true);
            long ms = Math.max(1, flushInterval.toMillis());
            s.scheduleWithFixedDelay(this::backgroundFlush, ms, ms, TimeUnit.MILLISECONDS);
            scheduler = s;
        }
        return scheduler;
    }

    /** 시험용: 백그라운드 스레드가 있는지(데몬인지 확인). */
    boolean hasScheduler() {
        synchronized (queueLock) {
            return scheduler != null;
        }
    }

    private void backgroundFlush() {
        try {
            flushQueue(false);
        } catch (RuntimeException e) {
            log.log(Level.WARNING, "onesdk: 백그라운드 큐 비우기 실패", e);
        }
    }

    private Map<String, Object> takeBatch() {
        synchronized (queueLock) {
            if (events.isEmpty() && users.isEmpty()) return null;
            Map<String, Object> body = new LinkedHashMap<>();
            if (!events.isEmpty()) {
                int n = Math.min(batchSize, events.size());
                body.put("events", new ArrayList<>(events.subList(0, n)));
                events = new ArrayList<>(events.subList(n, events.size()));
            }
            if (!users.isEmpty()) {
                int n = Math.min(batchSize, users.size());
                body.put("users", new ArrayList<>(users.subList(0, n)));
                users = new ArrayList<>(users.subList(n, users.size()));
            }
            return body;
        }
    }

    private void flushQueue(boolean throwErrors) {
        OneMessageException last = null;
        flushLock.lock();
        try {
            Map<String, Object> body;
            while ((body = takeBatch()) != null) {
                try {
                    Map<String, Object> result = call("POST", "/v1/track", null, body, null);
                    Object rejected = result.get("rejected");
                    if (rejected instanceof List && !((List<?>) rejected).isEmpty()) {
                        log.warning("onesdk: /v1/track 거부 " + ((List<?>) rejected).size() + "건: " + rejected);
                    }
                } catch (OneMessageException e) {
                    last = e;
                    log.log(Level.SEVERE, "onesdk: 이벤트 " + size(body.get("events")) + "건 · 사용자 "
                            + size(body.get("users")) + "건 전송 실패(버림): " + e.getMessage());
                }
            }
        } finally {
            flushLock.unlock();
        }
        if (throwErrors && last != null) throw last;
    }

    private static int size(Object list) {
        return list instanceof List ? ((List<?>) list).size() : 0;
    }

    // ───────────────────────── 내부: HTTP ─────────────────────────

    private Map<String, Object> call(String method, String path, Map<String, String> query, Object body, String idempotencyKey) {
        return Json.asMap(await(requestAsync(method, path, query, body, idempotencyKey)));
    }

    CompletableFuture<Object> requestAsync(String method, String path, Map<String, String> query, Object body,
                                           String idempotencyKey) {
        URI uri = URI.create(endpoint + path + queryString(query));
        HttpRequest.BodyPublisher publisher = body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(Json.write(body).getBytes(StandardCharsets.UTF_8));
        HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Authorization", "Bearer " + serverKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .method(method, publisher);
        if (idempotencyKey != null) rb.header("Idempotency-Key", idempotencyKey);
        HttpRequest request = rb.build();
        CompletableFuture<Object> result = new CompletableFuture<>();
        attempt(request, method + " " + path, 0, result);
        return result;
    }

    private void attempt(HttpRequest request, String label, int attempt, CompletableFuture<Object> result) {
        if (result.isDone()) return; // 호출한 쪽이 취소함
        CompletableFuture<HttpResponse<byte[]>> sent;
        try {
            sent = http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (RuntimeException e) {
            result.completeExceptionally(e);
            return;
        }
        sent.whenComplete((resp, err) -> {
            try {
                if (err != null) {
                    Throwable cause = unwrap(err);
                    if (!(cause instanceof IOException)) {
                        result.completeExceptionally(cause);
                        return;
                    }
                    if (attempt >= maxRetries) {
                        result.completeExceptionally(OneMessageException.network(cause));
                        return;
                    }
                    long delay = retry.backoffMillis(attempt);
                    log.warning("onesdk: " + label + " 네트워크 오류, " + delay + "ms 뒤 재시도(" + (attempt + 1) + "/"
                            + maxRetries + "): " + cause);
                    later(delay, () -> attempt(request, label, attempt + 1, result));
                    return;
                }
                int status = resp.statusCode();
                if (status >= 200 && status < 300) {
                    byte[] bytes = resp.body();
                    String text = bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
                    Object parsed;
                    try {
                        parsed = text.isBlank() ? new LinkedHashMap<String, Object>() : Json.parse(text);
                    } catch (IllegalArgumentException e) {
                        parsed = new LinkedHashMap<String, Object>();
                    }
                    result.complete(parsed);
                    return;
                }
                if (RetryPolicy.isRetryable(status) && attempt < maxRetries) {
                    long delay = retry.delayMillis(attempt, status, resp.headers().firstValue("Retry-After").orElse(null));
                    log.warning("onesdk: " + label + " → " + status + ", " + delay + "ms 뒤 재시도(" + (attempt + 1) + "/"
                            + maxRetries + ")");
                    later(delay, () -> attempt(request, label, attempt + 1, result));
                    return;
                }
                result.completeExceptionally(OneMessageException.fromResponse(status, resp.headers(), resp.body()));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
    }

    private static void later(long delayMillis, Runnable task) {
        if (delayMillis <= 0) {
            CompletableFuture.runAsync(task);
        } else {
            CompletableFuture.runAsync(task, CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS));
        }
    }

    private static Throwable unwrap(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    private static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new OneMessageException("요청을 기다리다 스레드가 중단되었습니다", 0, "interrupted", null, null, e);
        } catch (CancellationException e) {
            throw new OneMessageException("요청이 취소되었습니다", 0, "canceled", null, null, e);
        } catch (ExecutionException e) {
            Throwable cause = unwrap(e);
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw OneMessageException.network(cause);
        }
    }

    private static String seg(String id) {
        if (id == null || id.isEmpty()) throw Check.invalid("경로 ID 는 비어 있지 않은 문자열이어야 합니다");
        return URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static Map<String, String> query(String key, String value) {
        Map<String, String> q = new LinkedHashMap<>();
        if (value != null) q.put(key, value);
        return q;
    }

    private static String queryString(Map<String, String> query) {
        if (query == null || query.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : query.entrySet()) {
            if (e.getValue() == null) continue;
            sb.append(sb.length() == 0 ? '?' : '&')
                    .append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    private static Map<String, Object> unsubscribeBody(String channel, String address) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("channel", Check.notNull(channel, "channel"));
        body.put("address", Check.notNull(address, "address"));
        return body;
    }

    private static List<Object> toMaps(Collection<? extends JsonWritable> items) {
        Check.notNull(items, "items");
        List<Object> list = new ArrayList<>(items.size());
        for (JsonWritable item : items) list.add(Check.notNull(item, "항목").toMap());
        return list;
    }

    // ───────────────────────── 빌더 ─────────────────────────

    /** {@link OneMessage} 빌더. */
    public static final class Builder {
        private final String serverKey;
        private String endpoint = DEFAULT_ENDPOINT;
        private Duration timeout = Duration.ofSeconds(10);
        private int maxRetries = 3;
        private Duration flushInterval = Duration.ofSeconds(5);
        private int batchSize = 500;
        private HttpClient httpClient;
        private Logger logger;
        private Duration retryBase = Duration.ofMillis(500);
        private Duration retryMax = Duration.ofSeconds(30);

        private Builder(String serverKey) {
            if (serverKey == null || serverKey.isBlank()) {
                throw Check.invalid("serverKey 가 필요합니다(콘솔 > 연동의 서버 키 omk_srv_…)");
            }
            if (serverKey.startsWith("omk_pub_")) {
                throw Check.invalid("클라이언트 키(omk_pub_…)는 서버 SDK 에 쓸 수 없습니다. 서버 키(omk_srv_…)를 넣으세요");
            }
            this.serverKey = serverKey.trim();
        }

        /** API 주소(기본 {@code https://msg.onecloud.im}). */
        public Builder endpoint(String endpoint) {
            Check.notNull(endpoint, "endpoint");
            String e = endpoint.trim();
            if (!e.startsWith("http://") && !e.startsWith("https://")) {
                throw Check.invalid("endpoint 는 http:// 또는 https:// 로 시작해야 합니다: " + endpoint);
            }
            while (e.endsWith("/")) e = e.substring(0, e.length() - 1);
            this.endpoint = e;
            return this;
        }

        /** 요청 하나의 시간 제한(기본 10초). */
        public Builder timeout(Duration timeout) {
            if (timeout == null || timeout.isZero() || timeout.isNegative()) throw Check.invalid("timeout 은 0 보다 커야 합니다");
            this.timeout = timeout;
            return this;
        }

        /** 429 · 5xx · 네트워크 오류 재시도 횟수(기본 3). */
        public Builder maxRetries(int maxRetries) {
            if (maxRetries < 0) throw Check.invalid("maxRetries 는 0 이상이어야 합니다");
            this.maxRetries = maxRetries;
            return this;
        }

        /** 이벤트 큐 비우기 주기(기본 5초). */
        public Builder flushInterval(Duration flushInterval) {
            if (flushInterval == null || flushInterval.isZero() || flushInterval.isNegative()) {
                throw Check.invalid("flushInterval 은 0 보다 커야 합니다");
            }
            this.flushInterval = flushInterval;
            return this;
        }

        /** 한 번에 보내는 이벤트 · 사용자 수(기본 500, 최대 1000). */
        public Builder batchSize(int batchSize) {
            if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) throw Check.invalid("batchSize 는 1~1000 사이여야 합니다");
            this.batchSize = batchSize;
            return this;
        }

        /** 직접 만든 {@link HttpClient}(프록시 · TLS 설정 등). 이 경우 연결 시간 제한은 그 클라이언트 설정을 따른다. */
        public Builder httpClient(HttpClient httpClient) {
            this.httpClient = httpClient;
            return this;
        }

        /** 로거(기본 {@code java.util.logging} 의 {@code im.onecloud.onesdk}). */
        public Builder logger(Logger logger) {
            this.logger = logger;
            return this;
        }

        /** 재시도 백오프 기준 · 최대(기본 0.5초 · 30초). 보통 바꿀 필요 없음. */
        public Builder retryBackoff(Duration base, Duration max) {
            this.retryBase = Check.notNull(base, "base");
            this.retryMax = Check.notNull(max, "max");
            return this;
        }

        public OneMessage build() {
            return new OneMessage(this);
        }
    }
}
