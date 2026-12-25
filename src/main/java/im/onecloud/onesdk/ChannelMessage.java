package im.onecloud.onesdk;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 채널 메시지. 채널마다 정적 팩토리가 있고, 돌려받은 객체의 메서드로 선택 필드를 채운다.
 * 모든 문자열 필드에 Liquid 개인화({@code {{ user.name | default: "고객" }}})를 쓸 수 있다.
 *
 * <pre>{@code
 * ChannelMessage.push("주문 완료", "곧 출발해요").url("myapp://orders/42").data("orderId", "42");
 * ChannelMessage.webpush("세일", "오늘만", "https://shop.example.com/sale").icon("https://…/icon.png");
 * ChannelMessage.sms("[쇼핑몰] 쿠폰 도착").from("0212345678");
 * ChannelMessage.alimtalk("tpl_123").variable("orderNo", "A-1").fallback("lms", "주문 A-1 접수");
 * ChannelMessage.brandmsg("text", "I", "새 상품 안내").button("보러 가기", "web", "https://m.shop", null);
 * ChannelMessage.rcs("lms").title("안내").text("본문");
 * ChannelMessage.email("주문 확인").html("<p>감사합니다</p>").fromName("쇼핑몰");
 * ChannelMessage.webhook("https://example.com/hook").method("PUT").header("X-Token", "…");
 * }</pre>
 * 아직 이 SDK 에 메서드가 없는 새 필드는 {@code set(키, 값)} 으로 넣는다({@code content} 안 필드).
 */
public abstract class ChannelMessage implements JsonWritable {
    private final String channel;
    /** {@code content} 객체 */
    final Map<String, Object> content = new LinkedHashMap<>();

    ChannelMessage(String channel) {
        this.channel = channel;
    }

    /** 채널 이름({@code push}, {@code webpush}, {@code sms}, {@code alimtalk}, {@code brandmsg}, {@code rcs}, {@code email}, {@code webhook}). */
    public String getChannel() {
        return channel;
    }

    void put(String key, Object value) {
        Check.notNull(key, "key");
        if (value == null) content.remove(key);
        else content.put(key, value);
    }

    @SuppressWarnings("unchecked")
    void addTo(String listKey, Object item) {
        ((List<Object>) content.computeIfAbsent(listKey, k -> new ArrayList<>())).add(item);
    }

    @SuppressWarnings("unchecked")
    void putIn(String mapKey, String key, Object value) {
        ((Map<String, Object>) content.computeIfAbsent(mapKey, k -> new LinkedHashMap<>())).put(key, value);
    }

    static Map<String, Object> fallbackMap(String type, String text, String subject) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", Check.notNull(type, "type"));
        if (text != null) m.put("text", text);
        if (subject != null) m.put("subject", subject);
        return m;
    }

    /** 채널별 최상위 필드(알림톡 templateId 등). */
    void writeTop(Map<String, Object> m) {}

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("channel", channel);
        writeTop(m);
        if (!content.isEmpty()) m.put("content", new LinkedHashMap<>(content));
        return m;
    }

    @Override
    public String toString() {
        return "ChannelMessage" + toMap();
    }

    // ───────────────────────── 팩토리 ─────────────────────────

    /** 앱 푸시. */
    public static Push push(String title, String body) {
        return new Push(title, body);
    }

    /** 웹 푸시. */
    public static WebPush webpush(String title, String body, String url) {
        return new WebPush(title, body, url);
    }

    /** 문자(SMS · LMS · MMS 자동). */
    public static Sms sms(String text) {
        return new Sms(text);
    }

    /** 알림톡(승인된 템플릿). */
    public static Alimtalk alimtalk(String templateId) {
        return new Alimtalk(templateId);
    }

    /** 브랜드 메시지. kind: text|image|wide|wide_item_list, targeting: I|N|M. */
    public static BrandMsg brandmsg(String kind, String targeting, String text) {
        return new BrandMsg(kind, targeting, text);
    }

    /** RCS. kind: sms|lms|mms|template. */
    public static Rcs rcs(String kind) {
        return new Rcs(kind);
    }

    /** 이메일. */
    public static Email email(String subject) {
        return new Email(subject);
    }

    /** 고객 웹훅 호출(기본 POST). */
    public static Webhook webhook(String url) {
        return new Webhook(url);
    }

    // ───────────────────────── 채널별 ─────────────────────────

    /** 앱 푸시 내용. */
    public static final class Push extends ChannelMessage {
        Push(String title, String body) {
            super("push");
            put("title", Check.notNull(title, "title"));
            put("body", Check.notNull(body, "body"));
        }

        public Push image(String url) { put("image", url); return this; }
        public Push url(String url) { put("url", url); return this; }
        public Push button(String id, String label, String url) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", Check.notNull(id, "id"));
            b.put("label", Check.notNull(label, "label"));
            if (url != null) b.put("url", url);
            addTo("buttons", b);
            return this;
        }
        public Push data(String key, String value) { putIn("data", key, value); return this; }
        public Push data(Map<String, String> data) { if (data != null) data.forEach(this::data); return this; }
        public Push sound(String sound) { put("sound", sound); return this; }
        public Push badge(int badge) { put("badge", badge); return this; }
        /** {@code high} 또는 {@code normal}. */
        public Push priority(String priority) { put("priority", priority); return this; }
        public Push collapseKey(String collapseKey) { put("collapseKey", collapseKey); return this; }
        public Push androidChannelId(String channelId) { putIn("android", "channelId", channelId); return this; }
        public Push androidColor(String color) { putIn("android", "color", color); return this; }
        public Push iosSubtitle(String subtitle) { putIn("ios", "subtitle", subtitle); return this; }
        public Push iosThreadId(String threadId) { putIn("ios", "threadId", threadId); return this; }
        /** {@code passive}, {@code active}, {@code time-sensitive}. */
        public Push iosInterruptionLevel(String level) { putIn("ios", "interruptionLevel", level); return this; }
        /** 언어별 제목 · 본문(기기 언어에 맞춰 고름). */
        public Push locale(String locale, String title, String body) {
            Map<String, Object> l = new LinkedHashMap<>();
            if (title != null) l.put("title", title);
            if (body != null) l.put("body", body);
            putIn("locales", locale, l);
            return this;
        }
        public Push set(String key, Object value) { put(key, value); return this; }
    }

    /** 웹 푸시 내용. */
    public static final class WebPush extends ChannelMessage {
        WebPush(String title, String body, String url) {
            super("webpush");
            put("title", Check.notNull(title, "title"));
            put("body", Check.notNull(body, "body"));
            put("url", Check.notNull(url, "url"));
        }

        public WebPush icon(String url) { put("icon", url); return this; }
        public WebPush image(String url) { put("image", url); return this; }
        public WebPush button(String id, String label, String url) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("id", Check.notNull(id, "id"));
            b.put("label", Check.notNull(label, "label"));
            b.put("url", Check.notNull(url, "url"));
            addTo("buttons", b);
            return this;
        }
        public WebPush requireInteraction(boolean value) { put("requireInteraction", value); return this; }
        public WebPush locale(String locale, String title, String body) {
            Map<String, Object> l = new LinkedHashMap<>();
            if (title != null) l.put("title", title);
            if (body != null) l.put("body", body);
            putIn("locales", locale, l);
            return this;
        }
        public WebPush set(String key, Object value) { put(key, value); return this; }
    }

    /** 문자 내용. */
    public static final class Sms extends ChannelMessage {
        Sms(String text) {
            super("sms");
            put("text", Check.notNull(text, "text"));
        }

        public Sms subject(String subject) { put("subject", subject); return this; }
        public Sms image(String url) { addTo("images", Check.notNull(url, "url")); return this; }
        /** {@code auto}(기본), {@code sms}, {@code lms}, {@code mms}. */
        public Sms type(String type) { put("type", type); return this; }
        /** 승인된 발신번호. */
        public Sms from(String from) { put("from", from); return this; }
        public Sms set(String key, Object value) { put(key, value); return this; }
    }

    /** 알림톡 — {@code templateId} · {@code variables} 는 최상위, 대체 문자는 {@code content.fallback}. */
    public static final class Alimtalk extends ChannelMessage {
        private final String templateId;
        private final Map<String, Object> variables = new LinkedHashMap<>();

        Alimtalk(String templateId) {
            super("alimtalk");
            this.templateId = Check.notNull(templateId, "templateId");
        }

        public Alimtalk variable(String key, String value) { variables.put(Check.notNull(key, "key"), value); return this; }
        public Alimtalk variables(Map<String, String> values) { if (values != null) variables.putAll(values); return this; }
        /** 대체 발송. type: {@code sms}, {@code lms}, {@code none}. */
        public Alimtalk fallback(String type, String text) { put("fallback", fallbackMap(type, text, null)); return this; }
        public Alimtalk fallback(String type, String text, String subject) { put("fallback", fallbackMap(type, text, subject)); return this; }
        public Alimtalk set(String key, Object value) { put(key, value); return this; }

        @Override
        void writeTop(Map<String, Object> m) {
            m.put("templateId", templateId);
            if (!variables.isEmpty()) m.put("variables", new LinkedHashMap<>(variables));
        }
    }

    /** 브랜드 메시지 내용. */
    public static final class BrandMsg extends ChannelMessage {
        BrandMsg(String kind, String targeting, String text) {
            super("brandmsg");
            put("kind", Check.notNull(kind, "kind"));
            put("targeting", Check.notNull(targeting, "targeting"));
            put("text", Check.notNull(text, "text"));
        }

        public BrandMsg image(String url, String link) {
            Map<String, Object> img = new LinkedHashMap<>();
            img.put("url", Check.notNull(url, "url"));
            if (link != null) img.put("link", link);
            put("image", img);
            return this;
        }
        /** type: {@code web} 또는 {@code app}. */
        public BrandMsg button(String name, String type, String urlMobile, String urlPc) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("name", Check.notNull(name, "name"));
            b.put("type", Check.notNull(type, "type"));
            b.put("urlMobile", Check.notNull(urlMobile, "urlMobile"));
            if (urlPc != null) b.put("urlPc", urlPc);
            addTo("buttons", b);
            return this;
        }
        public BrandMsg item(String title, String image, String url) {
            Map<String, Object> i = new LinkedHashMap<>();
            i.put("title", title);
            i.put("image", image);
            i.put("url", url);
            addTo("items", i);
            return this;
        }
        public BrandMsg fallback(String type, String text) { put("fallback", fallbackMap(type, text, null)); return this; }
        public BrandMsg set(String key, Object value) { put(key, value); return this; }
    }

    /** RCS 내용. */
    public static final class Rcs extends ChannelMessage {
        Rcs(String kind) {
            super("rcs");
            put("kind", Check.notNull(kind, "kind"));
        }

        public Rcs text(String text) { put("text", text); return this; }
        public Rcs title(String title) { put("title", title); return this; }
        public Rcs image(String url) { addTo("images", Check.notNull(url, "url")); return this; }
        public Rcs templateId(String templateId) { put("templateId", templateId); return this; }
        public Rcs variable(String key, String value) { putIn("variables", key, value); return this; }
        /** type: {@code url}, {@code dial}, {@code copy}. */
        public Rcs button(String label, String type, String value) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("label", Check.notNull(label, "label"));
            b.put("type", Check.notNull(type, "type"));
            b.put("value", Check.notNull(value, "value"));
            addTo("buttons", b);
            return this;
        }
        public Rcs fallback(String type, String text) { put("fallback", fallbackMap(type, text, null)); return this; }
        public Rcs set(String key, Object value) { put(key, value); return this; }
    }

    /** 이메일 내용. */
    public static final class Email extends ChannelMessage {
        Email(String subject) {
            super("email");
            put("subject", Check.notNull(subject, "subject"));
        }

        public Email html(String html) { put("html", html); return this; }
        public Email text(String text) { put("text", text); return this; }
        public Email preheader(String preheader) { put("preheader", preheader); return this; }
        public Email fromName(String fromName) { put("fromName", fromName); return this; }
        public Email fromEmail(String fromEmail) { put("fromEmail", fromEmail); return this; }
        public Email replyTo(String replyTo) { put("replyTo", replyTo); return this; }
        public Email set(String key, Object value) { put(key, value); return this; }
    }

    /** 고객 웹훅 호출 내용. */
    public static final class Webhook extends ChannelMessage {
        Webhook(String url) {
            super("webhook");
            put("url", Check.notNull(url, "url"));
            put("method", "POST");
        }

        /** {@code POST} 또는 {@code PUT}. */
        public Webhook method(String method) { put("method", method); return this; }
        public Webhook header(String name, String value) { putIn("headers", name, value); return this; }
        /** 본문(Liquid 문자열). */
        public Webhook body(String body) { put("body", body); return this; }
        public Webhook set(String key, Object value) { put(key, value); return this; }
    }
}
