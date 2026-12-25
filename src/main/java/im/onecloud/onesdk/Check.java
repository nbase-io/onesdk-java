package im.onecloud.onesdk;

/** SDK 안 입력 검증 — 실패하면 {@code status 0}, {@code code "invalid_request"} 인 {@link ValidationException}. */
final class Check {
    private Check() {
    }

    static ValidationException invalid(String message) {
        return new ValidationException(message, 0, "invalid_request", null, null);
    }

    static <T> T notNull(T value, String name) {
        if (value == null) throw invalid(name + " 가 필요합니다(null)");
        return value;
    }
}
