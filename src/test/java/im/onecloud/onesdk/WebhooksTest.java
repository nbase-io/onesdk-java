package im.onecloud.onesdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** sdk-spec.md 5절 공통 시험 벡터. */
class WebhooksTest {
    static final String SECRET = "whsec_test";
    static final long T = 1700000000L;
    static final String BODY = "{\"id\":\"evt_1\",\"type\":\"message.sent\"}";
    static final Instant NOW = Instant.ofEpochSecond(T);
    /** 여러 언어 SDK 가 맞춰 본 기대값(sdk-spec.md 3절). */
    static final String EXPECTED_V1 = "30cb788fc68af37efc8c0f07b7993f4f164ddb2e394ba3126d7b52b75ee0a917";

    static String expectedHex() throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] d = mac.doFinal((T + "." + BODY).getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static String header() throws Exception {
        return "t=" + T + ",v1=" + expectedHex();
    }

    @Test
    void vectorPasses() throws Exception {
        assertEquals(EXPECTED_V1, expectedHex());
        assertEquals(EXPECTED_V1, Webhooks.computeSignature(BODY, SECRET, T));
        WebhookEvent ev = Webhooks.verify(BODY, header(), SECRET, 300, NOW);
        assertEquals("evt_1", ev.getId());
        assertEquals("message.sent", ev.getType());
        assertEquals(2, ev.getRaw().size());
    }

    @Test
    void bytesBodyPasses() throws Exception {
        WebhookEvent ev = Webhooks.verify(BODY.getBytes(StandardCharsets.UTF_8), header(), SECRET, 300, NOW.plusSeconds(299));
        assertEquals("evt_1", ev.getId());
    }

    @Test
    void tamperedBodyFails() throws Exception {
        WebhookVerificationException e = assertThrows(WebhookVerificationException.class,
                () -> Webhooks.verify(BODY.replace("sent", "failed"), header(), SECRET, 300, NOW));
        assertEquals("invalid_signature", e.getCode());
        assertInstanceOf(OneMessageException.class, e);
    }

    @Test
    void wrongSecretFails() {
        assertThrows(WebhookVerificationException.class, () -> Webhooks.verify(BODY, header(), "whsec_other", 300, NOW));
    }

    @Test
    void oldAndFutureTimestampFail() throws Exception {
        String h = header();
        assertEquals("timestamp_out_of_range",
                assertThrows(WebhookVerificationException.class, () -> Webhooks.verify(BODY, h, SECRET, 300, NOW.plusSeconds(301))).getCode());
        assertThrows(WebhookVerificationException.class, () -> Webhooks.verify(BODY, h, SECRET, 300, NOW.minusSeconds(301)));
        assertEquals("evt_1", Webhooks.verify(BODY, h, SECRET, 600, NOW.plusSeconds(301)).getId());
    }

    @Test
    void multipleSignaturesOneValid() throws Exception {
        String h = "t=" + T + ",v1=" + "0".repeat(64) + ",v1=" + expectedHex();
        assertEquals("message.sent", Webhooks.verify(BODY, h, SECRET, 300, NOW).getType());
    }

    @Test
    void malformedHeadersFail() throws Exception {
        String hex = expectedHex();
        String[] bad = {null, "", "garbage", "v1=" + hex, "t=" + T, "t=abc,v1=" + hex, "t=" + T + ",v1=zz날"};
        for (String h : bad) {
            assertThrows(WebhookVerificationException.class, () -> Webhooks.verify(BODY, h, SECRET, 300, NOW), String.valueOf(h));
        }
    }
}
