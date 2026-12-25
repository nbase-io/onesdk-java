package im.onecloud.onesdk;

import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * OneMessage API 오류의 공통 부모(unchecked).
 *
 * <p>서버 오류 본문 {@code {"error": {"code", "message", "details"}, "requestId"}} 을 담는다.
 * 네트워크 오류로 끝내 실패하면 {@code status = 0}, {@code code = "network_error"}.
 * 하위 예외: {@link AuthenticationException}(401 · 403), {@link ValidationException}(400 · 422),
 * {@link RateLimitException}(429), {@link WebhookVerificationException}.
 */
public class OneMessageException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final String errorMessage;
    private final String requestId;
    private final List<Map<String, Object>> details;

    public OneMessageException(String message, int status, String code, String requestId,
                               List<Map<String, Object>> details, Throwable cause) {
        super(format(status, code, message, requestId), cause);
        this.status = status;
        this.code = code == null ? "unknown" : code;
        this.errorMessage = message;
        this.requestId = requestId;
        this.details = details == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(details));
    }

    public OneMessageException(String message, int status, String code) {
        this(message, status, code, null, null, null);
    }

    private static String format(int status, String code, String message, String requestId) {
        String s = "[" + status + " " + (code == null ? "unknown" : code) + "] " + message;
        return requestId == null ? s : s + " (requestId=" + requestId + ")";
    }

    /** HTTP 상태 코드. 네트워크 오류 · 웹훅 검증 실패는 0. */
    public int getStatus() {
        return status;
    }

    /** 오류 코드({@code invalid_request}, {@code unauthorized}, {@code rate_limited}, {@code network_error} …). */
    public String getCode() {
        return code;
    }

    /** 서버가 보낸 설명(상태 · 코드 접두 없이). */
    public String getErrorMessage() {
        return errorMessage;
    }

    /** 서버 요청 ID(문의할 때 알려 주세요). 없으면 null. */
    public String getRequestId() {
        return requestId;
    }

    /** 필드별 오류 {@code [{"path", "message"}]}. */
    public List<Map<String, Object>> getDetails() {
        return details;
    }

    // ───────────────────────── 내부 생성 ─────────────────────────

    static OneMessageException network(Throwable cause) {
        return new OneMessageException("네트워크 오류: " + cause, 0, "network_error", null, null, cause);
    }

    @SuppressWarnings("unchecked")
    static OneMessageException fromResponse(int status, HttpHeaders headers, byte[] body) {
        String code = null;
        String message = "HTTP " + status;
        String requestId = headers.firstValue("X-Request-Id").orElse(null);
        List<Map<String, Object>> details = new ArrayList<>();
        String text = body == null ? "" : new String(body, StandardCharsets.UTF_8);
        Object parsed = null;
        if (!text.isBlank()) {
            try {
                parsed = Json.parse(text);
            } catch (IllegalArgumentException ignored) {
                String snippet = text.length() > 200 ? text.substring(0, 200) : text;
                message = "HTTP " + status + ": " + snippet.trim();
            }
        }
        if (parsed instanceof Map) {
            Map<String, Object> root = (Map<String, Object>) parsed;
            Object err = root.get("error");
            if (err instanceof Map) {
                Map<String, Object> e = (Map<String, Object>) err;
                if (e.get("code") != null) code = String.valueOf(e.get("code"));
                if (e.get("message") != null) message = String.valueOf(e.get("message"));
                Object d = e.get("details");
                if (d instanceof List) {
                    for (Object item : (List<Object>) d) {
                        if (item instanceof Map) details.add((Map<String, Object>) item);
                    }
                }
            }
            if (root.get("requestId") != null) requestId = String.valueOf(root.get("requestId"));
        }
        if (code == null) code = defaultCode(status);
        if (status == 429) {
            Duration retryAfter = RetryPolicy.parseRetryAfter(headers.firstValue("Retry-After").orElse(null));
            return new RateLimitException(message, code, requestId, details, retryAfter);
        }
        if (status == 401 || status == 403) return new AuthenticationException(message, status, code, requestId, details);
        if (status == 400 || status == 422) return new ValidationException(message, status, code, requestId, details);
        return new OneMessageException(message, status, code, requestId, details, null);
    }

    private static String defaultCode(int status) {
        switch (status) {
            case 400: return "invalid_request";
            case 401: return "unauthorized";
            case 403: return "forbidden";
            case 404: return "not_found";
            case 409: return "conflict";
            case 413: return "payload_too_large";
            case 422: return "unprocessable";
            case 429: return "rate_limited";
            case 503: return "unavailable";
            default: return status >= 500 ? "internal" : "unknown";
        }
    }
}
