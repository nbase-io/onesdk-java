package im.onecloud.onesdk;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 주소 발송 · 캠페인 트리거 수신자. {@code userId} · {@code phone} · {@code email} 중 하나 이상.
 *
 * <pre>{@code
 * Recipient.user("u1").variable("orderNo", "A-1");
 * Recipient.phone("01012345678");
 * Recipient.email("a@example.com").userId("u2");
 * }</pre>
 */
public final class Recipient implements JsonWritable {
    private String userId;
    private String phone;
    private String email;
    private final Map<String, Object> variables = new LinkedHashMap<>();

    private Recipient() {}

    public static Recipient user(String userId) {
        return new Recipient().userId(userId);
    }

    public static Recipient phone(String phone) {
        return new Recipient().withPhone(phone);
    }

    public static Recipient email(String email) {
        return new Recipient().withEmail(email);
    }

    public Recipient userId(String userId) {
        this.userId = Check.notNull(userId, "userId");
        return this;
    }

    public Recipient withPhone(String phone) {
        this.phone = Check.notNull(phone, "phone");
        return this;
    }

    public Recipient withEmail(String email) {
        this.email = Check.notNull(email, "email");
        return this;
    }

    /** 개인화 변수({@code {{ vars.<키> }}}). */
    public Recipient variable(String key, Object value) {
        variables.put(Check.notNull(key, "key"), value);
        return this;
    }

    public Recipient variables(Map<String, ?> values) {
        if (values != null) variables.putAll(values);
        return this;
    }

    public String getUserId() {
        return userId;
    }

    public String getPhone() {
        return phone;
    }

    public String getEmail() {
        return email;
    }

    @Override
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (userId != null) m.put("userId", userId);
        if (phone != null) m.put("phone", phone);
        if (email != null) m.put("email", email);
        if (!variables.isEmpty()) m.put("variables", new LinkedHashMap<>(variables));
        return m;
    }

    @Override
    public String toString() {
        return "Recipient" + toMap();
    }
}
