package im.onecloud.onesdk;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 시험용 로컬 HTTP 서버(127.0.0.1, 임의 포트). 받은 요청을 기록하고 정해 둔 응답을 차례로 돌려준다. */
final class FakeServer implements AutoCloseable {
    static final class Recorded {
        final String method;
        final String path;
        final String rawQuery;
        final Map<String, String> headers;
        final String body;
        final long atNanos;

        Recorded(String method, String path, String rawQuery, Map<String, String> headers, String body) {
            this.method = method;
            this.path = path;
            this.rawQuery = rawQuery;
            this.headers = headers;
            this.body = body;
            this.atNanos = System.nanoTime();
        }

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        Map<String, Object> json() {
            return Json.asMap(Json.parse(body));
        }
    }

    private static final class Reply {
        final int status;
        final String body;
        final Map<String, String> headers;

        Reply(int status, String body, Map<String, String> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers;
        }
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "fake-server");
        t.setDaemon(true);
        return t;
    });
    private final List<Recorded> requests = new ArrayList<>();
    private final List<Reply> replies = new ArrayList<>();

    FakeServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    FakeServer reply(int status, String body) {
        return reply(status, body, Map.of());
    }

    FakeServer reply(int status, String body, Map<String, String> headers) {
        synchronized (this) {
            replies.add(new Reply(status, body, headers));
        }
        return this;
    }

    synchronized List<Recorded> requests() {
        return new ArrayList<>(requests);
    }

    List<Recorded> waitFor(int count, long timeoutMillis) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        synchronized (this) {
            while (requests.size() < count) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) throw new AssertionError("요청 " + count + "개를 기다렸지만 " + requests.size() + "개만 왔습니다");
                wait(left);
            }
            return new ArrayList<>(requests);
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        byte[] bodyBytes;
        try (InputStream in = ex.getRequestBody()) {
            bodyBytes = in.readAllBytes();
        }
        Map<String, String> headers = new LinkedHashMap<>();
        ex.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.isEmpty() ? "" : v.get(0)));
        Recorded rec = new Recorded(ex.getRequestMethod(), ex.getRequestURI().getRawPath(), ex.getRequestURI().getRawQuery(),
                headers, new String(bodyBytes, StandardCharsets.UTF_8));
        Reply reply;
        synchronized (this) {
            requests.add(rec);
            reply = replies.isEmpty() ? new Reply(200, "{}", Map.of()) : replies.remove(0);
            notifyAll();
        }
        byte[] out = reply.body == null ? new byte[0] : reply.body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.getResponseHeaders().add("X-Request-Id", "req_header");
        reply.headers.forEach((k, v) -> ex.getResponseHeaders().add(k, v));
        ex.sendResponseHeaders(reply.status, out.length == 0 ? -1 : out.length);
        try (OutputStream os = ex.getResponseBody()) {
            if (out.length > 0) os.write(out);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
