package im.onecloud.onesdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonAndModelTest {
    @Test
    void writesScalarsAndEscapes() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "따옴표\" 역슬래시\\ 줄\n탭\t\u0001");
        m.put("i", 42);
        m.put("l", 9_000_000_000L);
        m.put("d", 1.5);
        m.put("whole", 3.0);
        m.put("b", true);
        m.put("n", null);
        m.put("list", Arrays.asList(1, "a", null));
        m.put("arr", new int[] {1, 2});
        m.put("at", Instant.parse("2026-12-17T03:00:00.123456Z"));
        assertEquals("{\"s\":\"따옴표\\\" 역슬래시\\\\ 줄\\n탭\\t\\u0001\",\"i\":42,\"l\":9000000000,\"d\":1.5,\"whole\":3,"
                + "\"b\":true,\"n\":null,\"list\":[1,\"a\",null],\"arr\":[1,2],\"at\":\"2026-12-17T03:00:00.123Z\"}", Json.write(m));
        assertThrows(ValidationException.class, () -> Json.write(Double.NaN));
        assertThrows(ValidationException.class, () -> Json.write(new Object()));
        // 빈 객체는 {} (배열 아님)
        Map<String, Object> empty = new LinkedHashMap<>();
        empty.put("props", Map.of());
        empty.put("items", List.of());
        assertEquals("{\"props\":{},\"items\":[]}", Json.write(empty));
    }

    @Test
    void parsesRoundTrip() {
        Object v = Json.parse(" {\"a\":[1,-2.5,1e3,true,false,null,\"x\\u00e9\\n\"],\"b\":{},\"c\":[],\"big\":123456789012345678901234567890} ");
        Map<String, Object> m = Json.asMap(v);
        assertEquals(List.of(1L, -2.5, 1000.0, true, false), ((List<?>) m.get("a")).subList(0, 5));
        assertEquals("xé\n", ((List<?>) m.get("a")).get(6));
        assertEquals(Map.of(), m.get("b"));
        assertEquals(List.of(), m.get("c"));
        assertEquals(new BigInteger("123456789012345678901234567890"), m.get("big"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":}"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("[1,2"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{} x"));
    }

    @Test
    void targetsSerialize() {
        assertEquals("{\"all\":true}", Json.write(Target.all()));
        assertEquals("{\"segmentId\":\"seg_1\"}", Json.write(Target.segment("seg_1")));
        assertEquals("{\"deviceIds\":[\"d1\"]}", Json.write(Target.deviceIds("d1")));
        assertEquals("{\"recipients\":[{\"email\":\"a@b.com\",\"variables\":{\"k\":1}}]}",
                Json.write(Target.recipients(Recipient.email("a@b.com").variable("k", 1))));
        Map<String, Object> tree = new LinkedHashMap<>();
        tree.put("op", "and");
        tree.put("rules", List.of(Map.of("field", "tags.grade")));
        assertEquals("{\"filter\":{\"op\":\"and\",\"rules\":[{\"field\":\"tags.grade\"}]}}", Json.write(Target.filter(tree)));
    }

    @Test
    void channelMessagesSerialize() {
        assertEquals("{\"channel\":\"webpush\",\"content\":{\"title\":\"t\",\"body\":\"b\",\"url\":\"https://x\",\"icon\":\"i\","
                        + "\"buttons\":[{\"id\":\"b1\",\"label\":\"보기\",\"url\":\"https://y\"}],\"requireInteraction\":true}}",
                Json.write(ChannelMessage.webpush("t", "b", "https://x").icon("i").button("b1", "보기", "https://y").requireInteraction(true)));
        assertEquals("{\"channel\":\"push\",\"content\":{\"title\":\"t\",\"body\":\"b\",\"android\":{\"channelId\":\"c\"},"
                        + "\"ios\":{\"threadId\":\"th\"},\"locales\":{\"en\":{\"title\":\"Hi\",\"body\":\"Yo\"}},\"badge\":1}}",
                Json.write(ChannelMessage.push("t", "b").androidChannelId("c").iosThreadId("th").locale("en", "Hi", "Yo").badge(1)));
        assertEquals("{\"channel\":\"brandmsg\",\"content\":{\"kind\":\"text\",\"targeting\":\"I\",\"text\":\"안내\","
                        + "\"buttons\":[{\"name\":\"보기\",\"type\":\"web\",\"urlMobile\":\"https://m\"}],\"fallback\":{\"type\":\"none\"}}}",
                Json.write(ChannelMessage.brandmsg("text", "I", "안내").button("보기", "web", "https://m", null).fallback("none", null)));
        assertEquals("{\"channel\":\"rcs\",\"content\":{\"kind\":\"template\",\"templateId\":\"r1\",\"variables\":{\"a\":\"b\"},"
                        + "\"buttons\":[{\"label\":\"전화\",\"type\":\"dial\",\"value\":\"0212345678\"}]}}",
                Json.write(ChannelMessage.rcs("template").templateId("r1").variable("a", "b").button("전화", "dial", "0212345678")));
        assertEquals("{\"channel\":\"email\",\"content\":{\"subject\":\"s\",\"html\":\"<p>h</p>\",\"fromName\":\"샵\",\"replyTo\":\"r@x\"}}",
                Json.write(ChannelMessage.email("s").html("<p>h</p>").fromName("샵").replyTo("r@x")));
        assertEquals("{\"channel\":\"webhook\",\"content\":{\"url\":\"https://h\",\"method\":\"PUT\",\"headers\":{\"X-T\":\"1\"},\"body\":\"{{ user.name }}\"}}",
                Json.write(ChannelMessage.webhook("https://h").method("PUT").header("X-T", "1").body("{{ user.name }}")));
        assertEquals("{\"channel\":\"sms\",\"content\":{\"text\":\"t\",\"images\":[\"https://i\"],\"type\":\"mms\",\"future\":1}}",
                Json.write(ChannelMessage.sms("t").image("https://i").type("mms").set("future", 1)));
    }

    @Test
    void userTagMixRejected() {
        assertThrows(ValidationException.class, () -> User.builder("u").tag("a", 1).tagOps(TagOp.unset("b")));
        assertEquals("invalid_request", assertThrows(ValidationException.class, () -> Event.of("", "x")).getCode());
        assertTrue(Event.of("u", "x").getId().length() == 36);
    }
}
