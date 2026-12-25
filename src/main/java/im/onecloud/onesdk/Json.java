package im.onecloud.onesdk;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 의존성 없는 최소 JSON 직렬화 · 파서(내부용).
 *
 * <p>쓰기: null · 문자열 · 숫자 · boolean · Map · Iterable · 배열 · 시각(Instant 등 → ISO 8601 UTC) · UUID · enum.
 * 읽기: 객체 → {@code LinkedHashMap<String,Object>}, 배열 → {@code ArrayList<Object>},
 * 정수 → {@code Long}(범위를 넘으면 {@code BigInteger}), 실수 → {@code Double}.
 */
final class Json {
    private static final DateTimeFormatter ISO_MILLIS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

    private Json() {}

    static String iso(Instant instant) {
        return ISO_MILLIS.format(instant.truncatedTo(ChronoUnit.MILLIS));
    }

    // ───────────────────────── 쓰기 ─────────────────────────

    static String write(Object value) {
        StringBuilder sb = new StringBuilder(128);
        writeValue(sb, value);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof JsonWritable) {
            writeValue(sb, ((JsonWritable) v).toMap());
        } else if (v instanceof CharSequence) {
            writeString(sb, v.toString());
        } else if (v instanceof Boolean) {
            sb.append(((Boolean) v) ? "true" : "false");
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw Check.invalid("JSON 은 NaN · 무한대를 표현할 수 없습니다");
            }
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append((long) d);
            } else {
                sb.append(BigDecimal.valueOf(d).toPlainString());
            }
        } else if (v instanceof BigDecimal) {
            sb.append(((BigDecimal) v).toPlainString());
        } else if (v instanceof Number) {
            sb.append(v.toString());
        } else if (v instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(e.getKey()));
                sb.append(':');
                writeValue(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof Iterable) {
            sb.append('[');
            boolean first = true;
            for (Object item : (Iterable<?>) v) {
                if (!first) sb.append(',');
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
        } else if (v.getClass().isArray()) {
            sb.append('[');
            int n = Array.getLength(v);
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(',');
                writeValue(sb, Array.get(v, i));
            }
            sb.append(']');
        } else if (v instanceof Instant) {
            writeString(sb, iso((Instant) v));
        } else if (v instanceof OffsetDateTime) {
            writeString(sb, iso(((OffsetDateTime) v).toInstant()));
        } else if (v instanceof ZonedDateTime) {
            writeString(sb, iso(((ZonedDateTime) v).toInstant()));
        } else if (v instanceof Date) {
            writeString(sb, iso(((Date) v).toInstant()));
        } else if (v instanceof LocalDate || v instanceof UUID || v instanceof Character) {
            writeString(sb, v.toString());
        } else if (v instanceof Enum) {
            writeString(sb, ((Enum<?>) v).name());
        } else if (v instanceof Optional) {
            writeValue(sb, ((Optional<?>) v).orElse(null));
        } else {
            throw Check.invalid("JSON 으로 바꿀 수 없는 값: " + v.getClass().getName());
        }
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    // ───────────────────────── 읽기 ─────────────────────────

    static Object parse(String text) {
        Parser p = new Parser(text);
        p.skipWs();
        Object value = p.readValue();
        p.skipWs();
        if (p.pos != text.length()) {
            throw p.error("JSON 뒤에 남은 문자가 있습니다");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Collections.emptyMap();
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " (위치 " + pos + ")");
        }

        void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        Object readValue() {
            if (pos >= s.length()) throw error("JSON 이 갑자기 끝났습니다");
            char c = s.charAt(pos);
            switch (c) {
                case '{': return readObject();
                case '[': return readArray();
                case '"': return readString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
                    throw error("알 수 없는 문자 '" + c + "'");
            }
        }

        private void expect(String word) {
            if (!s.startsWith(word, pos)) throw error("'" + word + "' 이(가) 와야 합니다");
            pos += word.length();
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // {
            skipWs();
            if (peek() == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                if (peek() != '"') throw error("객체 키는 문자열이어야 합니다");
                String key = readString();
                skipWs();
                if (peek() != ':') throw error("':' 이 와야 합니다");
                pos++;
                skipWs();
                map.put(key, readValue());
                skipWs();
                char c = peek();
                pos++;
                if (c == ',') continue;
                if (c == '}') return map;
                pos--;
                throw error("',' 또는 '}' 가 와야 합니다");
            }
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; // [
            skipWs();
            if (peek() == ']') {
                pos++;
                return list;
            }
            while (true) {
                skipWs();
                list.add(readValue());
                skipWs();
                char c = peek();
                pos++;
                if (c == ',') continue;
                if (c == ']') return list;
                pos--;
                throw error("',' 또는 ']' 가 와야 합니다");
            }
        }

        private char peek() {
            if (pos >= s.length()) throw error("JSON 이 갑자기 끝났습니다");
            return s.charAt(pos);
        }

        private String readString() {
            pos++; // "
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= s.length()) throw error("문자열이 닫히지 않았습니다");
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) throw error("잘못된 이스케이프");
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > s.length()) throw error("잘못된 \\u 이스케이프");
                            try {
                                sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            } catch (NumberFormatException ex) {
                                throw error("잘못된 \\u 이스케이프");
                            }
                            pos += 4;
                            break;
                        default:
                            throw error("잘못된 이스케이프 \\" + e);
                    }
                } else if (c < 0x20) {
                    throw error("문자열 안에 제어 문자가 있습니다");
                } else {
                    sb.append(c);
                }
            }
        }

        private Object readNumber() {
            int start = pos;
            boolean fractional = false;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c >= '0' && c <= '9') {
                    pos++;
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    fractional = true;
                    pos++;
                } else {
                    break;
                }
            }
            String num = s.substring(start, pos);
            try {
                if (fractional) return Double.parseDouble(num);
                try {
                    return Long.parseLong(num);
                } catch (NumberFormatException overflow) {
                    return new BigInteger(num);
                }
            } catch (NumberFormatException ex) {
                throw error("잘못된 숫자 " + num);
            }
        }
    }
}
