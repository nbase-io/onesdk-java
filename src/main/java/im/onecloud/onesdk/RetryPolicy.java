package im.onecloud.onesdk;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.concurrent.ThreadLocalRandom;

/** 재시도 규칙(내부용): 429 · 5xx · 네트워크 오류만, 지수 백오프 + ±20% 지터, 429 는 Retry-After 와 큰 값. */
final class RetryPolicy {
    private final long baseMillis;
    private final long maxMillis;

    RetryPolicy(Duration base, Duration max) {
        this.baseMillis = Math.max(0, base.toMillis());
        this.maxMillis = Math.max(0, max.toMillis());
    }

    static boolean isRetryable(int status) {
        return status == 429 || (status >= 500 && status <= 599);
    }

    /** attempt 는 0 부터. */
    long backoffMillis(int attempt) {
        double raw = baseMillis * Math.pow(2, Math.min(attempt, 30));
        double jittered = raw * ThreadLocalRandom.current().nextDouble(0.8, 1.2);
        return (long) Math.max(0, Math.min(maxMillis, jittered));
    }

    long delayMillis(int attempt, int status, String retryAfterHeader) {
        long delay = backoffMillis(attempt);
        if (status == 429) {
            Duration retryAfter = parseRetryAfter(retryAfterHeader);
            if (retryAfter != null) delay = Math.max(delay, retryAfter.toMillis());
        }
        return delay;
    }

    /** {@code Retry-After}: 초(소수 허용) 또는 HTTP 날짜. 해석할 수 없으면 null. */
    static Duration parseRetryAfter(String value) {
        if (value == null || value.isBlank()) return null;
        String v = value.trim();
        try {
            double seconds = Double.parseDouble(v);
            if (Double.isNaN(seconds) || seconds < 0) return Duration.ZERO;
            return Duration.ofMillis((long) Math.ceil(seconds * 1000));
        } catch (NumberFormatException ignored) {
            // HTTP 날짜일 수 있다
        }
        try {
            Instant when = ZonedDateTime.parse(v, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration d = Duration.between(Instant.now(), when);
            return d.isNegative() ? Duration.ZERO : d;
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
