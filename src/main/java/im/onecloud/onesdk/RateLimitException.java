package im.onecloud.onesdk;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/** 429 — 속도 한도 초과(재시도를 모두 쓴 뒤). {@link #getRetryAfter()} 는 서버가 알려 준 대기 시간. */
public class RateLimitException extends OneMessageException {
    private static final long serialVersionUID = 1L;

    private final Duration retryAfter;

    public RateLimitException(String message, String code, String requestId,
                              List<Map<String, Object>> details, Duration retryAfter) {
        super(message, 429, code, requestId, details, null);
        this.retryAfter = retryAfter;
    }

    /** {@code Retry-After} 헤더 값. 헤더가 없으면 null. */
    public Duration getRetryAfter() {
        return retryAfter;
    }
}
