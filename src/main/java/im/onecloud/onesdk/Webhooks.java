package im.onecloud.onesdk;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 고객 웹훅 서명 검증.
 *
 * <p>헤더 {@code OneMessage-Signature: t=<unix초>,v1=<hex>} 의 v1 은 {@code HMAC-SHA256(secret, "<t>.<본문 원문>")} 의 16진수다.
 * 본문은 반드시 받은 그대로(파싱 전 원문) 넘긴다.
 *
 * <pre>{@code
 * WebhookEvent event = Webhooks.verify(rawBody, request.getHeader("OneMessage-Signature"), secret);
 * }</pre>
 */
public final class Webhooks {
    /** 서명 헤더 이름. */
    public static final String SIGNATURE_HEADER = "OneMessage-Signature";
    /** 기본 허용 시각 차이(초). */
    public static final long DEFAULT_TOLERANCE_SEC = 300;

    private Webhooks() {}

    public static WebhookEvent verify(String rawBody, String signatureHeader, String secret) {
        return verify(rawBody, signatureHeader, secret, DEFAULT_TOLERANCE_SEC, Instant.now());
    }

    public static WebhookEvent verify(String rawBody, String signatureHeader, String secret, long toleranceSec) {
        return verify(rawBody, signatureHeader, secret, toleranceSec, Instant.now());
    }

    /** 서명 · 시각을 확인하고 이벤트를 돌려준다. 실패하면 {@link WebhookVerificationException}. {@code now} 는 시험용. */
    public static WebhookEvent verify(String rawBody, String signatureHeader, String secret, long toleranceSec, Instant now) {
        if (rawBody == null) throw new WebhookVerificationException("본문이 없습니다", "invalid_payload");
        return verify(rawBody.getBytes(StandardCharsets.UTF_8), signatureHeader, secret, toleranceSec, now);
    }

    public static WebhookEvent verify(byte[] rawBody, String signatureHeader, String secret) {
        return verify(rawBody, signatureHeader, secret, DEFAULT_TOLERANCE_SEC, Instant.now());
    }

    public static WebhookEvent verify(byte[] rawBody, String signatureHeader, String secret, long toleranceSec, Instant now) {
        if (secret == null || secret.isEmpty()) {
            throw new WebhookVerificationException("웹훅 비밀(secret)이 비어 있습니다", "invalid_signature");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new WebhookVerificationException("OneMessage-Signature 헤더가 없습니다", "invalid_signature");
        }
        if (rawBody == null) throw new WebhookVerificationException("본문이 없습니다", "invalid_payload");

        Long timestamp = null;
        List<String> signatures = new ArrayList<>();
        for (String part : signatureHeader.split(",")) {
            int eq = part.indexOf('=');
            if (eq < 0) continue;
            String key = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (key.equals("t")) {
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException e) {
                    throw new WebhookVerificationException("서명 헤더의 t 가 정수가 아닙니다", "invalid_signature");
                }
            } else if (key.equals("v1") && !value.isEmpty()) {
                signatures.add(value.toLowerCase(java.util.Locale.ROOT));
            }
        }
        if (timestamp == null || signatures.isEmpty()) {
            throw new WebhookVerificationException("서명 헤더 형식이 올바르지 않습니다(t=<unix초>,v1=<hex>)", "invalid_signature");
        }

        long current = (now == null ? Instant.now() : now).getEpochSecond();
        if (Math.abs(current - timestamp) > toleranceSec) {
            throw new WebhookVerificationException("서명 시각이 허용 범위를 벗어났습니다", "timestamp_out_of_range");
        }

        byte[] expected = computeSignature(rawBody, secret, timestamp).getBytes(StandardCharsets.US_ASCII);
        boolean ok = false;
        for (String sig : signatures) {
            // MessageDigest.isEqual 은 상수 시간 비교
            if (MessageDigest.isEqual(expected, sig.getBytes(StandardCharsets.UTF_8))) ok = true;
        }
        if (!ok) throw new WebhookVerificationException("서명이 일치하지 않습니다", "invalid_signature");

        Object parsed;
        try {
            parsed = Json.parse(new String(rawBody, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new WebhookVerificationException("본문이 올바른 JSON 이 아닙니다", "invalid_payload");
        }
        if (!(parsed instanceof Map)) {
            throw new WebhookVerificationException("본문이 JSON 객체가 아닙니다", "invalid_payload");
        }
        return new WebhookEvent(Json.asMap(parsed));
    }

    /** {@code t} 와 본문으로 v1 서명(16진수 소문자)을 만든다. 시험 · 디버깅용. */
    public static String computeSignature(String rawBody, String secret, long timestamp) {
        return computeSignature(rawBody.getBytes(StandardCharsets.UTF_8), secret, timestamp);
    }

    public static String computeSignature(byte[] rawBody, String secret, long timestamp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((timestamp + ".").getBytes(StandardCharsets.US_ASCII));
            byte[] digest = mac.doFinal(rawBody);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HmacSHA256 을 쓸 수 없습니다", e);
        }
    }
}
