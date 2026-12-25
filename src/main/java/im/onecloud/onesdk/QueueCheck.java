package im.onecloud.onesdk;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** 메시지 큐 입력 검증(내부용) — 실패하면 {@code invalid_request} 인 {@link MessageQueueException}. */
final class QueueCheck {
    static final long MAX_UINT32 = (1L << 32) - 1;

    private QueueCheck() {
    }

    static String queue(String name) {
        if (name == null || name.isEmpty() || bytes(name) > 255) {
            throw MessageQueueException.invalid("큐 이름은 1~255바이트 문자열이어야 합니다");
        }
        return name;
    }

    /** AMQP 짧은 문자열(없으면 null). */
    static String shortText(String value, String name) {
        if (value != null && bytes(value) > 255) throw MessageQueueException.invalid(name + " 은 255바이트를 넘을 수 없습니다");
        return value;
    }

    static long range(long value, String name, long min, long max) {
        if (value < min || value > max) {
            throw MessageQueueException.invalid(name + " 은 " + min + "~" + max + " 사이여야 합니다");
        }
        return value;
    }

    /** 밀리초로 바꾼다. */
    static long millis(Duration value, String name, long min, long max) {
        if (value == null) throw MessageQueueException.invalid(name + " 가 필요합니다(null)");
        long ms;
        try {
            ms = value.toMillis();
        } catch (ArithmeticException e) {
            ms = -1;
        }
        if (ms < min || ms > max) {
            throw MessageQueueException.invalid(name + " 은 " + min + "~" + max + "밀리초 사이여야 합니다");
        }
        return ms;
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
