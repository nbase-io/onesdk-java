package im.onecloud.onesdk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * 메시지 큐 접속. 실제 엔진이 필요한 시험은 {@code ONESDK_TEST_AMQP_URL} 이 있을 때만 돈다:
 * <pre>
 *   docker run -d --rm --name onesdk-mq -p 127.0.0.1:5673:5672 -p 127.0.0.1:15673:15672 rabbitmq:4.4.2-management-alpine
 *   ONESDK_TEST_AMQP_URL=amqp://guest:guest@127.0.0.1:5673   (guest 는 엔진 이미지의 기본 시험 계정)
 *   ONESDK_TEST_MQ_MANAGEMENT=http://127.0.0.1:15673 을 더하면 자기 접속을 강제로 끊어 재접속까지 본다
 * </pre>
 */
class MessageQueueTest {
    static String codeOf(Executable call) {
        try {
            call.execute();
            return "ok";
        } catch (MessageQueueException e) {
            return e.getCode();
        } catch (Throwable e) {
            return "다른 오류: " + e;
        }
    }

    @Test
    void 주소가_없거나_잘못되면_invalid_request_이고_비밀번호를_드러내지_않는다() {
        if (System.getenv("AMQP_URL") == null) assertEquals("invalid_request", codeOf(MessageQueue::connect));
        assertEquals("invalid_request", codeOf(() -> MessageQueue.connect("http://queue")));
        MessageQueueException e = assertThrows(MessageQueueException.class,
                () -> MessageQueue.connect("amqp://user:s3cr[et@host/vhost"));
        assertEquals("invalid_request", e.getCode());
        assertFalse(e.getMessage().contains("s3cr"));
        assertNull(e.getCause()); // 드라이버 예외의 문구에는 주소가 통째로 들어 있다
    }

    @Test
    void 잘못된_설정은_invalid_request() {
        assertEquals("invalid_request", codeOf(() -> new QueueDeclareOptions().type("stream")));
        assertEquals("invalid_request", codeOf(() -> new QueueDeclareOptions().maxLength(0)));
        assertEquals("invalid_request", codeOf(() -> new QueueDeclareOptions().messageTtl(Duration.ZERO)));
        assertEquals("invalid_request",
                codeOf(() -> new QueueDeclareOptions().type(QueueDeclareOptions.TYPE_CLASSIC).deliveryLimit(3).toArguments()));
        assertEquals("invalid_request", codeOf(() -> new QueueConsumeOptions().prefetch(0)));
        assertEquals("invalid_request", codeOf(() -> new QueueSendOptions().header("k", new Object())));
        assertEquals("invalid_request", codeOf(() -> new QueueSendOptions().messageId("가".repeat(86))));
        assertEquals("invalid_request", codeOf(() -> new MessageQueueOptions().timeout(Duration.ZERO)));
        assertEquals("invalid_request", codeOf(() -> QueueCheck.queue("")));
        assertEquals("invalid_request", codeOf(() -> QueueCheck.queue("q".repeat(256))));
    }

    @Test
    void declare_인자() {
        assertEquals(Map.of("x-queue-type", "quorum"), new QueueDeclareOptions().toArguments());
        assertEquals(Map.of("x-queue-type", "quorum", "x-max-length", 10L, "x-message-ttl", 60_000L, "x-delivery-limit", 5L,
                        "x-dead-letter-exchange", "", "x-dead-letter-routing-key", "dead"),
                new QueueDeclareOptions().maxLength(10).messageTtl(Duration.ofMinutes(1)).deliveryLimit(5)
                        .deadLetterQueue("dead").toArguments());
    }

    @Test
    void 드라이버가_없으면_driver_missing() throws Exception {
        URL sdk = MessageQueue.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader only = new URLClassLoader(new URL[] {sdk}, ClassLoader.getPlatformClassLoader())) {
            Class<?> type = only.loadClass(MessageQueue.class.getName());
            type.getDeclaredMethods(); // 리플렉션으로 훑어도(Spring 등) 드라이버를 찾지 않는다
            Throwable e = assertThrows(java.lang.reflect.InvocationTargetException.class,
                    () -> type.getMethod("connect", String.class).invoke(null, "amqp://a:b@127.0.0.1:1")).getCause();
            assertEquals("driver_missing", e.getClass().getMethod("getCode").invoke(e));
        }
    }

    @Test
    void 붙지_못하면_바로_connect_failed() {
        assertEquals("connect_failed", codeOf(() -> MessageQueue.connect("amqp://a:b@127.0.0.1:1")));
    }

    @Test
    void 믿을_수_없는_인증서면_아무것도_보내지_않는다(@TempDir Path dir) throws Exception {
        Path store = dir.resolve("self.p12");
        assertEquals(0, new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "a", "-keyalg", "RSA", "-dname", "CN=localhost", "-storetype", "PKCS12",
                "-keystore", store.toString(), "-storepass", "changeit").redirectErrorStream(true)
                .redirectOutput(dir.resolve("keytool.log").toFile()).start().waitFor());
        KeyStore keys = KeyStore.getInstance(store.toFile(), "changeit".toCharArray());
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, "changeit".toCharArray());
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(managers.getKeyManagers(), null, null);
        try (ServerSocket server = tls.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            CompletableFuture<Integer> received = CompletableFuture.supplyAsync(() -> {
                try (Socket s = server.accept()) {
                    return s.getInputStream().read();
                } catch (IOException e) {
                    return -1; // 상대가 인증서를 거절하고 끊음
                }
            });
            MessageQueueException e = assertThrows(MessageQueueException.class,
                    () -> MessageQueue.connect("amqps://a:b@127.0.0.1:" + server.getLocalPort()));
            assertEquals("connect_failed", e.getCode());
            assertInstanceOf(SSLException.class, e.getCause());
            assertEquals(-1, received.get());
        }
    }

    /** 끊어 볼 수 있는 TCP 중계. */
    static final class Proxy implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();

        Proxy(String host, int port) throws IOException {
            thread(() -> {
                while (true) {
                    Socket in = server.accept();
                    Socket out = new Socket(host, port);
                    sockets.add(in);
                    sockets.add(out);
                    thread(() -> in.getInputStream().transferTo(out.getOutputStream()));
                    thread(() -> out.getInputStream().transferTo(in.getOutputStream()));
                }
            });
        }

        int port() {
            return server.getLocalPort();
        }

        @Override
        public void close() throws IOException {
            server.close();
            for (Socket s : sockets) s.close();
        }

        private static void thread(Executable work) {
            Thread t = new Thread(() -> {
                try {
                    work.execute();
                } catch (Throwable ignored) {
                    // 끊김
                }
            });
            t.setDaemon(true);
            t.start();
        }
    }

    @Nested
    @Timeout(120)
    @EnabledIfEnvironmentVariable(named = "ONESDK_TEST_AMQP_URL", matches = ".+")
    class 실제_엔진 {
        final String url = System.getenv("ONESDK_TEST_AMQP_URL");
        final List<MessageQueue> open = new ArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();

        Logger quiet() {
            Logger quiet = Logger.getAnonymousLogger();
            quiet.setUseParentHandlers(false);
            quiet.addHandler(new Handler() {
                @Override
                public void publish(LogRecord record) {
                    logs.add(record.getMessage());
                }

                @Override
                public void flush() {
                }

                @Override
                public void close() {
                }
            });
            return quiet;
        }

        MessageQueue connect(MessageQueueOptions options) {
            MessageQueue mq = MessageQueue.connect(url, options.timeout(Duration.ofSeconds(30)).logger(quiet()));
            open.add(mq);
            return mq;
        }

        MessageQueue connect() {
            return connect(new MessageQueueOptions());
        }

        String queueName() {
            return "onesdk-test-" + UUID.randomUUID();
        }

        void until(BooleanSupplier check) throws InterruptedException {
            long end = System.currentTimeMillis() + 40_000;
            while (!check.getAsBoolean()) {
                if (System.currentTimeMillis() > end) throw new AssertionError("시간 안에 일어나지 않음 " + logs);
                Thread.sleep(25);
            }
        }

        @AfterEach
        void closeAll() {
            open.forEach(MessageQueue::close);
        }

        @Test
        void 계정이나_가상_호스트가_틀리면_unauthorized() {
            String secret = UUID.randomUUID().toString();
            URI u = URI.create(url);
            MessageQueueException e = assertThrows(MessageQueueException.class,
                    () -> MessageQueue.connect("amqp://nobody:" + secret + "@" + u.getHost() + ":" + u.getPort()));
            assertEquals("unauthorized", e.getCode());
            for (Throwable t = e; t != null; t = t.getCause()) assertFalse(String.valueOf(t.getMessage()).contains(secret));
            assertEquals("unauthorized", codeOf(() -> MessageQueue.connect(url.replaceAll("/$", "") + "/none-" + secret)));
        }

        @Test
        void 보낸_것을_그대로_받는다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            mq.declare(q); // 같은 설정이면 다시 불러도 된다
            List<QueueMessage> got = new CopyOnWriteArrayList<>();
            Map<String, Object> order = Map.of("order", "A-1", "이름", "주문", "n", 3L);
            String id = mq.send(q, order, new QueueSendOptions().header("kind", "test").header("n", 7).correlationId("c1"));
            mq.send(q, "안녕");
            mq.send(q, new byte[] {0, (byte) 255, 1});
            String own = mq.send(q, List.of(1L), new QueueSendOptions().messageId("m-1").contentType("application/x-test"));
            mq.consume(q, got::add, new QueueConsumeOptions().prefetch(1));
            until(() -> got.size() == 4);
            QueueMessage first = got.get(0);
            assertEquals(4, UUID.fromString(id).version());
            assertEquals(id, first.getId());
            assertEquals("application/json", first.getContentType());
            assertEquals("c1", first.getCorrelationId());
            assertFalse(first.isRedelivered());
            assertEquals(order, first.jsonMap());
            assertEquals(Map.of("kind", "test", "n", 7), first.getHeaders());
            assertEquals("안녕", got.get(1).text());
            assertEquals("text/plain", got.get(1).getContentType());
            assertArrayEquals(new byte[] {0, (byte) 255, 1}, got.get(2).getBody());
            assertEquals("application/octet-stream", got.get(2).getContentType());
            assertEquals("m-1", own);
            assertEquals("m-1", got.get(3).getId());
            assertEquals("application/x-test", got.get(3).getContentType());
            assertEquals(List.of(1L), got.get(3).json());

            Map<String, Object> cycle = new HashMap<>();
            cycle.put("self", cycle);
            assertEquals("invalid_request", codeOf(() -> mq.send(q, cycle)));
            assertEquals("invalid_request", codeOf(() -> mq.send(q, null)));
            assertEquals("invalid_request", codeOf(() -> mq.send(q, new byte[16 * 1024 * 1024 + 1])));
        }

        @Test
        void 없는_큐는_queue_not_found_설정이_다르면_queue_mismatch_그_뒤에도_계속_쓴다() {
            MessageQueue mq = connect();
            assertEquals("queue_not_found", codeOf(() -> mq.send(queueName(), "x")));
            assertEquals("queue_not_found", codeOf(() -> mq.consume(queueName(), m -> { })));
            String q = queueName();
            mq.declare(q);
            assertEquals("queue_mismatch", codeOf(() -> mq.declare(q, new QueueDeclareOptions().maxLength(5))));
            assertEquals("ok", codeOf(() -> mq.send(q, "y")));
            assertEquals(List.of(), logs); // 다시 접속하지 않았다
        }

        @Test
        void 여러_스레드가_함께_보내도_저장_확인이_맞는다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            List<String> results = new CopyOnWriteArrayList<>();
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                boolean missing = i % 2 == 0;
                Thread t = new Thread(() -> {
                    for (int n = 0; n < 50; n++) results.add(missing + ":" + codeOf(() -> mq.send(missing ? q + "-x" : q, "m")));
                });
                threads.add(t);
                t.start();
            }
            for (Thread t : threads) t.join();
            assertEquals(200, results.stream().filter("true:queue_not_found"::equals).count());
            assertEquals(200, results.stream().filter("false:ok"::equals).count());
        }

        @Test
        void prefetch_만큼_동시에_처리한다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            for (int i = 0; i < 6; i++) mq.send(q, i);
            AtomicInteger running = new AtomicInteger();
            AtomicInteger max = new AtomicInteger();
            AtomicInteger done = new AtomicInteger();
            mq.consume(q, m -> {
                max.accumulateAndGet(running.incrementAndGet(), Math::max);
                Thread.sleep(200);
                running.decrementAndGet();
                done.incrementAndGet();
            }, new QueueConsumeOptions().prefetch(3));
            until(() -> done.get() == 6);
            assertEquals(3, max.get());
        }

        @Test
        void 허용_횟수를_넘게_실패하면_실패_큐로_간다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            String dead = queueName();
            mq.declare(dead);
            mq.declare(q, new QueueDeclareOptions().deliveryLimit(2).deadLetterQueue(dead));
            AtomicInteger tries = new AtomicInteger();
            List<String> failed = new CopyOnWriteArrayList<>();
            mq.consume(dead, m -> failed.add(m.text()));
            mq.consume(q, m -> {
                tries.incrementAndGet();
                throw new IllegalStateException("일부러 실패");
            }, new QueueConsumeOptions().retryDelay(Duration.ZERO));
            mq.send(q, "문제 있는 메시지");
            until(() -> failed.size() == 1);
            assertEquals(3, tries.get());
            assertEquals(List.of("문제 있는 메시지"), failed);
        }

        @Test
        void close_는_처리_중인_메시지를_마친_뒤_끝난다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            CountDownLatch started = new CountDownLatch(1);
            AtomicBoolean finished = new AtomicBoolean();
            mq.consume(q, m -> {
                started.countDown();
                Thread.sleep(300);
                finished.set(true);
            });
            mq.send(q, "1");
            started.await();
            mq.close();
            mq.close(); // 여러 번 불러도 된다
            assertTrue(finished.get());
            assertEquals("closed", codeOf(() -> mq.send(q, "2")));
            AtomicInteger again = new AtomicInteger();
            connect().consume(q, m -> again.incrementAndGet());
            Thread.sleep(300);
            assertEquals(0, again.get()); // 완료로 알린 메시지는 다시 오지 않는다
        }

        @Test
        void close_가_시작돼도_처리_중인_함수는_다른_큐로_보낼_수_있다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            String next = queueName();
            mq.declare(q);
            mq.declare(next);
            CountDownLatch started = new CountDownLatch(1);
            List<String> codes = new CopyOnWriteArrayList<>();
            mq.consume(q, m -> {
                started.countDown();
                until(mq::isClosed); // close 가 시작된 뒤에
                Thread.sleep(200);
                codes.add(codeOf(() -> mq.declare(q)));
                codes.add(codeOf(() -> mq.consume(q, x -> { })));
                codes.add(codeOf(() -> mq.send(next, "넘김")));
            });
            mq.send(q, "원본");
            started.await();
            mq.close();
            assertEquals(List.of("closed", "closed", "ok"), codes);
            assertEquals("closed", codeOf(() -> mq.send(next, "늦음")));
            MessageQueue other = connect();
            List<String> left = new CopyOnWriteArrayList<>();
            List<String> moved = new CopyOnWriteArrayList<>();
            other.consume(q, m -> left.add(m.text()));
            other.consume(next, m -> moved.add(m.text()));
            until(() -> !moved.isEmpty());
            Thread.sleep(500);
            assertEquals(List.of("넘김"), moved);
            assertEquals(List.of(), left); // 원본은 완료됐다
        }

        @Test
        void close_는_보내던_것의_저장_확인까지_받고_끊는다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            List<String> codes = new CopyOnWriteArrayList<>();
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Thread t = new Thread(() -> {
                    String code;
                    do codes.add(code = codeOf(() -> mq.send(q, "x"))); while (code.equals("ok"));
                });
                threads.add(t);
                t.start();
            }
            until(() -> codes.size() > 20);
            mq.close();
            for (Thread t : threads) t.join();
            assertEquals(8, codes.stream().filter("closed"::equals).count());
            assertEquals(codes.size() - 8, codes.stream().filter("ok"::equals).count());
        }

        @Test
        void 끊긴_동안_close_해도_제한_시간_안에_끝난다() throws Exception {
            URI u = URI.create(url);
            Proxy proxy = new Proxy(u.getHost(), u.getPort());
            MessageQueue mq = MessageQueue.connect("amqp://" + u.getUserInfo() + "@127.0.0.1:" + proxy.port(),
                    new MessageQueueOptions().timeout(Duration.ofSeconds(3)).logger(quiet()));
            String q = queueName();
            mq.declare(q);
            CountDownLatch started = new CountDownLatch(1);
            List<String> codes = new CopyOnWriteArrayList<>();
            mq.consume(q, m -> {
                started.countDown();
                until(mq::isClosed);
                codes.add(codeOf(() -> mq.send(q, "못 보냄")));
            });
            mq.send(q, "1");
            started.await();
            proxy.close();
            until(() -> logs.stream().anyMatch(l -> l.contains("끊겨")));
            long start = System.currentTimeMillis();
            mq.close();
            assertTrue(System.currentTimeMillis() - start < 15_000);
            assertEquals(List.of("timeout"), codes);
            assertEquals("closed", codeOf(() -> mq.send(q, "2")));
        }

        @Test
        void stop_은_쉬는_중인_재시도를_바로_되돌리고_그만_받는다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            CountDownLatch failed = new CountDownLatch(1);
            QueueConsumer consumer = mq.consume(q, m -> {
                failed.countDown();
                throw new IllegalStateException("일부러 실패");
            }, new QueueConsumeOptions().retryDelay(Duration.ofMinutes(10)));
            mq.send(q, "1");
            failed.await();
            long start = System.currentTimeMillis();
            consumer.stop();
            assertTrue(System.currentTimeMillis() - start < 5_000);
            List<QueueMessage> got = new CopyOnWriteArrayList<>();
            mq.consume(q, got::add);
            until(() -> got.size() == 1);
            assertTrue(got.get(0).isRedelivered());
        }

        @Test
        @EnabledIfEnvironmentVariable(named = "ONESDK_TEST_MQ_MANAGEMENT", matches = ".+")
        void 접속이_끊기면_스스로_다시_붙어_이어서_받는다() throws Exception {
            String name = "onesdk-java-test-" + UUID.randomUUID();
            MessageQueue mq = connect(new MessageQueueOptions().name(name).maxReconnectDelay(Duration.ofSeconds(1)));
            String q = queueName();
            mq.declare(q);
            Set<String> got = ConcurrentHashMap.newKeySet();
            mq.consume(q, m -> got.add(m.text()));
            // 끊기는 동안에도 계속 보낸다 — 오류가 나면 같은 ID 로 다시 보낸다
            AtomicBoolean stop = new AtomicBoolean();
            List<String> sent = new CopyOnWriteArrayList<>();
            List<String> errors = new CopyOnWriteArrayList<>();
            Thread sending = new Thread(() -> {
                while (!stop.get()) {
                    String id = "m-" + sent.size();
                    String code;
                    while (!"ok".equals(code = codeOf(() -> mq.send(q, id, new QueueSendOptions().messageId(id))))) errors.add(code);
                    sent.add(id);
                }
            });
            sending.start();
            for (int round = 1; round <= 3; round++) {
                killConnection(name);
                int lost = round;
                until(() -> logs.stream().filter(l -> l.contains("끊겨")).count() == lost);
                String after = "after-" + round;
                mq.send(q, after); // 다시 붙을 때까지 기다렸다가 보낸다
                until(() -> got.contains(after));
            }
            stop.set(true);
            sending.join();
            until(() -> got.containsAll(sent));
            for (String code : errors) assertEquals("not_confirmed", code); // 시간 초과까지 기다리지 않고 바로 안다
        }

        @Test
        @EnabledIfEnvironmentVariable(named = "ONESDK_TEST_MQ_MANAGEMENT", matches = ".+")
        void 지워진_큐가_다시_생기면_이어서_받는다() throws Exception {
            MessageQueue mq = connect();
            String q = queueName();
            mq.declare(q);
            List<String> got = new CopyOnWriteArrayList<>();
            mq.consume(q, m -> got.add(m.text()));
            assertEquals(204, management("DELETE", "/api/queues/%2F/" + q).statusCode());
            until(() -> logs.stream().anyMatch(l -> l.contains("queue_not_found")));
            mq.declare(q);
            mq.send(q, "다시");
            until(() -> got.size() == 1);
        }

        HttpResponse<String> management(String method, String path) throws Exception {
            String auth = Base64.getEncoder().encodeToString(URI.create(url).getUserInfo().getBytes(StandardCharsets.UTF_8));
            return HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(System.getenv("ONESDK_TEST_MQ_MANAGEMENT") + path))
                            .header("Authorization", "Basic " + auth)
                            .method(method, HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        /** 관리 API 로 이 이름의 접속만 끊는다. */
        void killConnection(String name) throws Exception {
            for (int i = 0; i < 100; i++) { // 통계에 나타나기까지 몇 초 걸린다
                for (Object item : (List<?>) Json.parse(management("GET", "/api/connections").body())) {
                    Map<String, Object> c = Json.asMap(item);
                    if (!name.equals(Json.asMap(c.get("client_properties")).get("connection_name"))) continue;
                    String id = URLEncoder.encode((String) c.get("name"), StandardCharsets.UTF_8).replace("+", "%20");
                    if (management("DELETE", "/api/connections/" + id).statusCode() == 204) return;
                }
                Thread.sleep(200);
            }
            throw new AssertionError("접속을 찾지 못했습니다");
        }
    }
}
