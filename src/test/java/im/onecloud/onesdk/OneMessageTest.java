package im.onecloud.onesdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OneMessageTest {
    static final String KEY = "omk_srv_abcdefgh_00000000000000000000000000000000";
    static final Pattern UUID4 = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$");
    static final Logger QUIET = Logger.getLogger("onesdk-test");

    static {
        QUIET.setLevel(Level.OFF);
    }

    FakeServer server;
    OneMessage client;

    @BeforeEach
    void setUp() throws Exception {
        server = new FakeServer();
        client = newClient(500, Duration.ofMinutes(1), 3);
    }

    @AfterEach
    void tearDown() {
        try {
            client.close();
        } catch (OneMessageException ignored) {
            // 시험 끝 정리
        }
        server.close();
    }

    OneMessage newClient(int batchSize, Duration flushInterval, int maxRetries) {
        return OneMessage.builder(KEY)
                .endpoint(server.url() + "/")
                .batchSize(batchSize)
                .flushInterval(flushInterval)
                .maxRetries(maxRetries)
                .retryBackoff(Duration.ofMillis(10), Duration.ofMillis(50))
                .logger(QUIET)
                .build();
    }

    static SendRequest simpleRequest() {
        return SendRequest.builder(Target.all()).message(ChannelMessage.push("t", "b")).build();
    }

    // ───────────────────────── 발송 ─────────────────────────

    @Test
    void sendRequestShape() throws Exception {
        server.reply(202, "{\"id\":\"snd_1\",\"status\":\"queued\",\"estimate\":2}");
        SendRequest req = SendRequest.builder(Target.userIds("u1", "u2"))
                .name("장바구니 쿠폰")
                .category(SendRequest.CATEGORY_MARKETING)
                .message(ChannelMessage.push("제목", "본문").collapseKey("c1").data("deep_link", "app://x"))
                .message(ChannelMessage.alimtalk("tpl_1").variable("order_no", "A-1").fallback("lms", "대체"))
                .message(ChannelMessage.sms("문자").from("0212345678"))
                .throttlePerMinute(100)
                .sendAt(Instant.parse("2026-12-18T01:00:00Z"))
                .ignoreQuietHours(true)
                .label("xmas")
                .build();
        SendResult result = client.send(req);
        assertEquals("snd_1", result.getId());
        assertEquals("queued", result.getStatus());
        assertEquals(2L, result.getEstimate());

        FakeServer.Recorded r = server.waitFor(1, 5000).get(0);
        assertEquals("POST", r.method);
        assertEquals("/v1/messages", r.path);
        assertEquals("Bearer " + KEY, r.header("Authorization"));
        assertEquals("application/json", r.header("Content-Type"));
        assertTrue(r.header("User-Agent").startsWith("onesdk-java/1.0.0 (Java "), r.header("User-Agent"));
        assertTrue(UUID4.matcher(r.header("Idempotency-Key")).matches());
        String expected = "{\"name\":\"장바구니 쿠폰\",\"category\":\"marketing\",\"target\":{\"userIds\":[\"u1\",\"u2\"]},"
                + "\"messages\":[{\"channel\":\"push\",\"content\":{\"title\":\"제목\",\"body\":\"본문\",\"collapseKey\":\"c1\",\"data\":{\"deep_link\":\"app://x\"}}},"
                + "{\"channel\":\"alimtalk\",\"templateId\":\"tpl_1\",\"variables\":{\"order_no\":\"A-1\"},\"content\":{\"fallback\":{\"type\":\"lms\",\"text\":\"대체\"}}},"
                + "{\"channel\":\"sms\",\"content\":{\"text\":\"문자\",\"from\":\"0212345678\"}}],"
                + "\"schedule\":{\"sendAt\":\"2026-12-18T01:00:00.000Z\",\"mode\":\"fixed\"},\"throttlePerMinute\":100,"
                + "\"policy\":{\"ignoreQuietHours\":true},\"labels\":[\"xmas\"]}";
        assertEquals(expected, r.body);
    }

    @Test
    void sendWithGivenIdempotencyKey() throws Exception {
        server.reply(202, "{\"id\":\"snd_2\",\"status\":\"scheduled\"}");
        SendResult result = client.send(simpleRequest(), "order-42");
        assertNull(result.getEstimate());
        assertEquals("order-42", server.waitFor(1, 5000).get(0).header("Idempotency-Key"));
    }

    @Test
    void retry5xxKeepsIdempotencyKey() throws Exception {
        server.reply(500, "{\"error\":{\"code\":\"internal\",\"message\":\"boom\"}}");
        server.reply(503, "");
        server.reply(202, "{\"id\":\"snd_3\",\"status\":\"queued\"}");
        assertEquals("snd_3", client.send(simpleRequest()).getId());
        List<FakeServer.Recorded> reqs = server.waitFor(3, 5000);
        assertEquals(3, reqs.size());
        Set<String> keys = new HashSet<>();
        for (FakeServer.Recorded r : reqs) keys.add(r.header("Idempotency-Key"));
        assertEquals(1, keys.size());
    }

    @Test
    void retry429WaitsRetryAfter() throws Exception {
        server.reply(429, "{\"error\":{\"code\":\"rate_limited\",\"message\":\"slow\"}}", Map.of("Retry-After", "0.3"));
        server.reply(202, "{\"id\":\"snd_4\",\"status\":\"queued\"}");
        client.send(simpleRequest());
        List<FakeServer.Recorded> reqs = server.waitFor(2, 5000);
        long gapMillis = TimeUnit.NANOSECONDS.toMillis(reqs.get(1).atNanos - reqs.get(0).atNanos);
        assertTrue(gapMillis >= 280, "Retry-After 만큼 기다려야 함: " + gapMillis + "ms");
    }

    @Test
    void rateLimitExhausted() {
        for (int i = 0; i < 3; i++) {
            server.reply(429, "{\"error\":{\"code\":\"rate_limited\",\"message\":\"slow\"},\"requestId\":\"req_9\"}",
                    Map.of("Retry-After", "0"));
        }
        OneMessage c = newClient(500, Duration.ofMinutes(1), 2);
        RateLimitException e = assertThrows(RateLimitException.class, () -> c.send(simpleRequest()));
        assertEquals(429, e.getStatus());
        assertEquals("rate_limited", e.getCode());
        assertEquals("req_9", e.getRequestId());
        assertEquals(Duration.ZERO, e.getRetryAfter());
        assertEquals(3, server.requests().size());
        c.close();
    }

    @Test
    void badRequestNotRetried() {
        server.reply(400, "{\"error\":{\"code\":\"invalid_request\",\"message\":\"bad\",\"details\":[{\"path\":\"target\",\"message\":\"x\"}]},\"requestId\":\"req_1\"}");
        ValidationException e = assertThrows(ValidationException.class, () -> client.send(simpleRequest()));
        assertEquals(400, e.getStatus());
        assertEquals("invalid_request", e.getCode());
        assertEquals("bad", e.getErrorMessage());
        assertEquals("req_1", e.getRequestId());
        assertEquals("target", e.getDetails().get(0).get("path"));
        assertTrue(e.getMessage().contains("[400 invalid_request] bad"));
        assertEquals(1, server.requests().size());
    }

    @Test
    void unprocessableIsValidation() {
        server.reply(422, "{\"error\":{\"code\":\"unprocessable\",\"message\":\"tpl\"}}");
        assertThrows(ValidationException.class, () -> client.send(simpleRequest()));
    }

    @Test
    void authErrors() {
        server.reply(401, "{\"error\":{\"code\":\"unauthorized\",\"message\":\"no\"}}");
        server.reply(403, "{\"error\":{\"code\":\"forbidden\",\"message\":\"wrong key\"}}");
        assertEquals("unauthorized", assertThrows(AuthenticationException.class, () -> client.getMessage("snd_1")).getCode());
        assertEquals(403, assertThrows(AuthenticationException.class, () -> client.getMessage("snd_1")).getStatus());
        assertEquals(2, server.requests().size());
    }

    @Test
    void otherClientErrorIsBaseWithHeaderRequestId() {
        server.reply(409, "{\"error\":{\"code\":\"conflict\",\"message\":\"done\"}}");
        OneMessageException e = assertThrows(OneMessageException.class, () -> client.cancelMessage("snd_1"));
        assertSame(OneMessageException.class, e.getClass());
        assertEquals(409, e.getStatus());
        assertEquals("req_header", e.getRequestId());
        assertEquals(1, server.requests().size());
    }

    @Test
    void networkErrorRetriedThenFails() throws Exception {
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        OneMessage c = OneMessage.builder(KEY).endpoint("http://127.0.0.1:" + port).maxRetries(1)
                .retryBackoff(Duration.ofMillis(1), Duration.ofMillis(5)).logger(QUIET).build();
        OneMessageException e = assertThrows(OneMessageException.class, () -> c.getUser("u1"));
        assertEquals(0, e.getStatus());
        assertEquals("network_error", e.getCode());
        c.close();
    }

    @Test
    void sendAsyncCompletes() throws Exception {
        server.reply(500, "");
        server.reply(202, "{\"id\":\"snd_a\",\"status\":\"queued\",\"estimate\":7}");
        CompletableFuture<SendResult> f = client.sendAsync(simpleRequest());
        assertEquals(7L, f.get(5, TimeUnit.SECONDS).getEstimate());
        List<FakeServer.Recorded> reqs = server.waitFor(2, 5000);
        assertEquals(reqs.get(0).header("Idempotency-Key"), reqs.get(1).header("Idempotency-Key"));
    }

    @Test
    void sendAsyncFailsWithTypedException() {
        server.reply(401, "{\"error\":{\"code\":\"unauthorized\",\"message\":\"no\"}}");
        ExecutionException e = assertThrows(ExecutionException.class,
                () -> client.sendAsync(simpleRequest()).get(5, TimeUnit.SECONDS));
        assertInstanceOf(AuthenticationException.class, e.getCause());
    }

    @Test
    void backoffBounds() {
        RetryPolicy p = new RetryPolicy(Duration.ofMillis(500), Duration.ofSeconds(30));
        for (int i = 0; i < 50; i++) {
            long d0 = p.backoffMillis(0);
            long d1 = p.backoffMillis(1);
            assertTrue(d0 >= 400 && d0 <= 600, "attempt0 " + d0);
            assertTrue(d1 >= 800 && d1 <= 1200, "attempt1 " + d1);
            assertTrue(p.backoffMillis(20) <= 30_000);
        }
        assertEquals(7000, p.delayMillis(0, 429, "7"));
        assertTrue(p.delayMillis(0, 503, "7") <= 600);
        assertEquals(Duration.ofMillis(1500), RetryPolicy.parseRetryAfter("1.5"));
        assertNull(RetryPolicy.parseRetryAfter("soon"));
    }

    // ───────────────────────── 다른 경로 ─────────────────────────

    @Test
    void pathsAndBodies() throws Exception {
        client.getMessage("snd_1");
        client.cancelMessage("snd_1");
        client.getUser("user/1 a");
        client.deleteUser("u1");
        client.triggerCampaign("cmp_1", List.of(Recipient.user("u1").variable("order_no", "A-1"), Recipient.phone("01012345678")));
        client.triggerJourney("jr_1", List.of(JourneyUser.of("u1"), JourneyUser.of("u2", Map.of("cart_total", 3))));
        client.upsertProducts(Product.builder("p1").name("신발").price(39000).salePrice(29000).currency("KRW")
                .url("https://shop/p1").build());
        client.deleteProduct("p1");
        client.listTemplates("alimtalk");
        client.addUnsubscribe("sms", "01012345678");
        client.removeUnsubscribe("sms", "01012345678");
        client.listUnsubscribes("sms", "abc", 10);
        client.getStats(StatsQuery.builder().from(Instant.parse("2026-12-01T00:00:00Z")).interval("day").campaignId("cmp_1").build());
        client.triggerJourney("jr_2", "u9");

        List<FakeServer.Recorded> r = server.waitFor(14, 5000);
        String[][] expected = {
                {"GET", "/v1/messages/snd_1"}, {"DELETE", "/v1/messages/snd_1"}, {"GET", "/v1/users/user%2F1%20a"},
                {"DELETE", "/v1/users/u1"}, {"POST", "/v1/campaigns/cmp_1/trigger"}, {"POST", "/v1/journeys/jr_1/trigger"},
                {"PUT", "/v1/catalog/products"}, {"DELETE", "/v1/catalog/products/p1"}, {"GET", "/v1/templates"},
                {"POST", "/v1/unsubscribes"}, {"DELETE", "/v1/unsubscribes"}, {"GET", "/v1/unsubscribes"}, {"GET", "/v1/stats"},
                {"POST", "/v1/journeys/jr_2/trigger"},
        };
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i][0] + " " + expected[i][1], r.get(i).method + " " + r.get(i).path, "요청 " + i);
        }
        assertEquals("{\"recipients\":[{\"userId\":\"u1\",\"variables\":{\"order_no\":\"A-1\"}},{\"phone\":\"01012345678\"}]}", r.get(4).body);
        assertTrue(UUID4.matcher(r.get(4).header("Idempotency-Key")).matches());
        assertEquals("{\"users\":[{\"userId\":\"u1\"},{\"userId\":\"u2\",\"props\":{\"cart_total\":3}}]}", r.get(5).body);
        assertNull(r.get(5).header("Idempotency-Key")); // send · triggerCampaign 만 자동 키
        assertEquals("{\"products\":[{\"productId\":\"p1\",\"name\":\"신발\",\"price\":39000,\"salePrice\":29000,\"currency\":\"KRW\",\"url\":\"https://shop/p1\"}]}", r.get(6).body);
        assertEquals("channel=alimtalk", r.get(8).rawQuery);
        assertEquals("{\"channel\":\"sms\",\"address\":\"01012345678\"}", r.get(10).body);
        assertEquals("channel=sms&cursor=abc&limit=10", r.get(11).rawQuery);
        assertEquals("from=2026-12-01T00%3A00%3A00.000Z&interval=day&campaignId=cmp_1", r.get(12).rawQuery);
        assertEquals("{\"users\":[{\"userId\":\"u9\"}]}", r.get(13).body);
        assertNull(r.get(0).header("Idempotency-Key"));
        assertEquals("", r.get(0).body);
    }

    @Test
    void returnsParsedJson() {
        server.reply(200, "{\"userId\":\"u1\",\"tags\":{\"grade\":\"VIP\"},\"devices\":[{\"pushEnabled\":true}]}");
        Map<String, Object> user = client.getUser("u1");
        assertEquals("u1", user.get("userId"));
        assertEquals(Map.of("grade", "VIP"), user.get("tags"));
        assertEquals(List.of(Map.of("pushEnabled", true)), user.get("devices"));
    }

    // ───────────────────────── 사용량 · 한도 ─────────────────────────

    @Test
    void getBalanceRequestAndFields() throws Exception {
        server.reply(200, "{\"currency\":\"USD\",\"asOf\":\"2026-12-17T03:00:00.000Z\","
                + "\"monthToDate\":{\"from\":\"2026-12-01T00:00:00.000Z\",\"paidCharges\":12.345678,\"counts\":{\"sms\":1200,\"alimtalk\":300}},"
                + "\"monthlyCap\":{\"limit\":100,\"remaining\":87.654322},"
                + "\"dailyLimit\":{\"limit\":1000,\"used\":120,\"remaining\":880,\"timezone\":\"Asia/Seoul\",\"resetsAt\":\"2026-12-17T15:00:00.000Z\"},"
                + "\"billing\":{\"canSendPaid\":true,\"blockedReason\":null,\"message\":null},"
                + "\"workspaceCredit\":{\"currency\":\"USD\",\"remaining\":50,\"applicable\":50,\"updatedAt\":\"2026-12-17T02:00:00.000Z\"}}");
        Balance b = client.getBalance();

        FakeServer.Recorded r = server.waitFor(1, 5000).get(0);
        assertEquals("GET /v1/balance", r.method + " " + r.path);
        assertNull(r.rawQuery);
        assertEquals("Bearer " + KEY, r.header("Authorization"));
        assertNull(r.header("Idempotency-Key"));
        assertEquals("", r.body);

        assertEquals("USD", b.getCurrency());
        assertEquals("2026-12-17T03:00:00.000Z", b.getAsOf());
        assertEquals("2026-12-01T00:00:00.000Z", b.getMonthToDate().getFrom());
        assertEquals(12.345678, b.getMonthToDate().getPaidCharges(), 1e-9);
        assertEquals(Map.of("sms", 1200L, "alimtalk", 300L), b.getMonthToDate().getCounts());
        assertEquals(100.0, b.getMonthlyCap().getLimit(), 1e-9); // 정수 100 도 Double 로
        assertEquals(87.654322, b.getMonthlyCap().getRemaining(), 1e-9);
        assertEquals(1000L, b.getDailyLimit().getLimit());
        assertEquals(120L, b.getDailyLimit().getUsed());
        assertEquals(880L, b.getDailyLimit().getRemaining());
        assertEquals("Asia/Seoul", b.getDailyLimit().getTimezone());
        assertEquals("2026-12-17T15:00:00.000Z", b.getDailyLimit().getResetsAt());
        assertTrue(b.getBilling().canSendPaid());
        assertNull(b.getBilling().getBlockedReason());
        assertNull(b.getBilling().getMessage());
        assertNotNull(b.getWorkspaceCredit());
        assertEquals("USD", b.getWorkspaceCredit().getCurrency());
        assertEquals(50.0, b.getWorkspaceCredit().getRemaining(), 1e-9);
        assertEquals(50.0, b.getWorkspaceCredit().getApplicable(), 1e-9);
        assertEquals("2026-12-17T02:00:00.000Z", b.getWorkspaceCredit().getUpdatedAt());
        assertEquals("USD", b.getRaw().get("currency"));
    }

    @Test
    void getBalanceNullCapNullCreditBlocked() {
        server.reply(200, "{\"currency\":\"USD\",\"asOf\":\"2026-12-17T03:00:00.000Z\","
                + "\"monthToDate\":{\"from\":\"2026-12-01T00:00:00.000Z\",\"paidCharges\":0,\"counts\":{}},"
                + "\"monthlyCap\":{\"limit\":null,\"remaining\":null},"
                + "\"dailyLimit\":{\"limit\":1000,\"used\":0,\"remaining\":1000,\"timezone\":\"Asia/Seoul\",\"resetsAt\":\"2026-12-17T15:00:00.000Z\"},"
                + "\"billing\":{\"canSendPaid\":false,\"blockedReason\":\"app_suspended\",\"message\":\"App is suspended.\"},"
                + "\"workspaceCredit\":null}");
        Balance b = client.getBalance();
        assertTrue(b.getMonthToDate().getCounts().isEmpty());
        assertEquals(0.0, b.getMonthToDate().getPaidCharges(), 1e-9);
        assertNull(b.getMonthlyCap().getLimit());
        assertNull(b.getMonthlyCap().getRemaining());
        assertFalse(b.getBilling().canSendPaid());
        assertEquals("app_suspended", b.getBilling().getBlockedReason());
        assertEquals("App is suspended.", b.getBilling().getMessage());
        assertNull(b.getWorkspaceCredit());
    }

    @Test
    void getBalanceErrorsMapAsUsual() {
        server.reply(401, "{\"error\":{\"code\":\"unauthorized\",\"message\":\"no\"}}");
        assertEquals(401, assertThrows(AuthenticationException.class, () -> client.getBalance()).getStatus());
        assertEquals(1, server.requests().size());
    }

    @Test
    void builderValidation() {
        ValidationException e = assertThrows(ValidationException.class, () -> OneMessage.builder(""));
        assertEquals(0, e.getStatus());
        assertEquals("invalid_request", e.getCode());
        assertThrows(ValidationException.class, () -> OneMessage.builder("omk_pub_abc"));
        assertThrows(ValidationException.class, () -> OneMessage.builder(KEY).batchSize(1001));
        assertThrows(ValidationException.class, () -> OneMessage.builder(KEY).endpoint("msg.onecloud.im"));
        assertThrows(ValidationException.class, () -> SendRequest.builder(Target.all()).build());
        assertThrows(ValidationException.class, () -> SendRequest.builder(null));
        assertThrows(ValidationException.class, () -> client.getUser(""));
        try (OneMessage c = OneMessage.builder(KEY).build()) {
            assertEquals("https://msg.onecloud.im", c.getEndpoint());
            assertFalse(c.toString().contains(KEY));
        }
    }

    // ───────────────────────── 큐 · 배치 ─────────────────────────

    @Test
    void batchSizeTriggersFlushAndCloseFlushesRest() throws Exception {
        OneMessage c = newClient(2, Duration.ofMinutes(1), 3);
        c.track("u1", "order_completed", Map.of("revenue", 39000));
        c.track(Event.builder("u2", "cart_viewed").deviceId("d2").timestamp(Instant.parse("2026-12-17T03:00:01Z")).build());
        FakeServer.Recorded first = server.waitFor(1, 5000).get(0);
        assertEquals("POST /v1/track", first.method + " " + first.path);
        assertTrue(c.hasScheduler());
        List<?> events = (List<?>) first.json().get("events");
        assertEquals(2, events.size());
        assertFalse(first.json().containsKey("users"));
        Map<?, ?> e0 = (Map<?, ?>) events.get(0);
        assertTrue(UUID4.matcher((String) e0.get("id")).matches());
        assertEquals("u1", e0.get("userId"));
        assertEquals(Map.of("revenue", 39000L), e0.get("props"));
        assertTrue(((String) e0.get("ts")).endsWith("Z"));
        Map<?, ?> e1 = (Map<?, ?>) events.get(1);
        assertEquals("d2", e1.get("deviceId"));
        assertEquals("2026-12-17T03:00:01.000Z", e1.get("ts"));

        waitIdle(c);
        c.track("u3", "signup");
        Thread.sleep(100);
        assertEquals(1, server.requests().size());
        c.close();
        List<FakeServer.Recorded> reqs = server.waitFor(2, 5000);
        Map<?, ?> last = (Map<?, ?>) ((List<?>) reqs.get(1).json().get("events")).get(0);
        assertEquals("u3", last.get("userId"));
        OneMessageException closed = assertThrows(OneMessageException.class, () -> c.track("u4", "late"));
        assertEquals("closed", closed.getCode());
        assertEquals(0, closed.getStatus());
    }

    @Test
    void upsertUserGoesToUsersArray() throws Exception {
        client.upsertUser(User.builder("u1").email("a@b.com").birthDate("1990-01-02").tag("grade", "VIP")
                .tag("visit_count", 3).consent("sms", true).build());
        client.upsertUser(User.builder("u2").tagOps(TagOp.set("grade", "VIP"), TagOp.setOnce("first_source", "naver"),
                TagOp.unset("coupon"), TagOp.increment("visit_count"), TagOp.append("interests", "shoes"),
                TagOp.remove("interests", "bags"), TagOp.clearAll()).build());
        client.track("u1", "login");
        client.flush();
        FakeServer.Recorded r = server.waitFor(1, 5000).get(0);
        assertEquals(1, server.requests().size());
        String body = r.body;
        assertTrue(body.contains("\"users\":[{\"userId\":\"u1\",\"profile\":{\"email\":\"a@b.com\",\"birthDate\":\"1990-01-02\"},"
                + "\"tags\":{\"grade\":\"VIP\",\"visit_count\":3},\"consent\":{\"sms\":true}},"), body);
        assertTrue(body.contains("{\"userId\":\"u2\",\"tags\":[{\"op\":\"set\",\"key\":\"grade\",\"value\":\"VIP\"},"
                + "{\"op\":\"set_once\",\"key\":\"first_source\",\"value\":\"naver\"},{\"op\":\"unset\",\"key\":\"coupon\"},"
                + "{\"op\":\"increment\",\"key\":\"visit_count\",\"value\":1},{\"op\":\"append\",\"key\":\"interests\",\"value\":\"shoes\"},"
                + "{\"op\":\"remove\",\"key\":\"interests\",\"value\":\"bags\"},{\"op\":\"clear_all\"}]}"), body);
        assertEquals(1, ((List<?>) r.json().get("events")).size());
    }

    @Test
    void flushIntervalSendsWithoutExplicitFlush() throws Exception {
        OneMessage c = newClient(500, Duration.ofMillis(100), 3);
        c.track("u1", "tick");
        FakeServer.Recorded r = server.waitFor(1, 3000).get(0);
        assertEquals("tick", ((Map<?, ?>) ((List<?>) r.json().get("events")).get(0)).get("name"));
        c.close();
    }

    @Test
    void largeQueueSplitIntoBatches() throws Exception {
        OneMessage c = newClient(3, Duration.ofMinutes(1), 3);
        for (int i = 0; i < 7; i++) c.track("u" + i, "e");
        c.flush();
        waitIdle(c);
        int total = 0;
        for (FakeServer.Recorded r : server.requests()) {
            int n = ((List<?>) r.json().get("events")).size();
            assertTrue(n <= 3);
            total += n;
        }
        assertEquals(7, total);
        c.close();
    }

    @Test
    void flushFailureThrowsAndDropsBatch() {
        server.reply(400, "{\"error\":{\"code\":\"invalid_request\",\"message\":\"bad event\"}}");
        client.track("u1", "bad");
        assertThrows(ValidationException.class, client::flush);
        client.flush();
        assertEquals(1, server.requests().size());
    }

    @Test
    void schedulerThreadIsDaemon() throws Exception {
        client.track("u1", "x");
        Thread found = null;
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("onesdk-flush-")) found = t;
        }
        // 스레드는 첫 작업 때 만들어진다 — 주기 작업이 등록되어 있으면 곧 생긴다
        if (found == null) {
            client.flush();
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                if (t.getName().startsWith("onesdk-flush-")) found = t;
            }
        }
        if (found != null) assertTrue(found.isDaemon());
        assertTrue(client.hasScheduler());
    }

    @Test
    void manyThreadsTrackSafely() throws Exception {
        OneMessage c = newClient(50, Duration.ofMinutes(1), 3);
        Thread[] threads = new Thread[8];
        for (int n = 0; n < threads.length; n++) {
            final int id = n;
            threads[n] = new Thread(() -> {
                for (int i = 0; i < 25; i++) c.track("u" + id, "evt", Map.of("i", i));
            });
            threads[n].start();
        }
        for (Thread t : threads) t.join();
        c.close();
        Set<Object> ids = new HashSet<>();
        int total = 0;
        for (FakeServer.Recorded r : server.requests()) {
            for (Object e : (List<?>) r.json().get("events")) {
                ids.add(((Map<?, ?>) e).get("id"));
                total++;
            }
        }
        assertEquals(200, total);
        assertEquals(200, ids.size());
    }

    @Test
    void webhookStaticOnClient() {
        String body = "{\"id\":\"evt_1\",\"type\":\"message.sent\"}";
        String header = "t=1700000000,v1=" + Webhooks.computeSignature(body, "whsec_test", 1700000000L);
        WebhookEvent ev = OneMessage.verifyWebhook(body, header, "whsec_test", 300, Instant.ofEpochSecond(1700000000L));
        assertNotNull(ev);
        assertEquals("evt_1", ev.getId());
    }

    /** 백그라운드 비우기가 끝날 때까지 기다린다(시험용). */
    private static void waitIdle(OneMessage c) throws Exception {
        java.lang.reflect.Field f = OneMessage.class.getDeclaredField("flushLock");
        f.setAccessible(true);
        java.util.concurrent.locks.ReentrantLock lock = (java.util.concurrent.locks.ReentrantLock) f.get(c);
        lock.lock();
        lock.unlock();
    }
}
