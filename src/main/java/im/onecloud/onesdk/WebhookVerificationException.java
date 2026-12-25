package im.onecloud.onesdk;

/**
 * 웹훅 서명 · 시각 검증 실패. 코드: {@code invalid_signature}, {@code timestamp_out_of_range}, {@code invalid_payload}.
 */
public class WebhookVerificationException extends OneMessageException {
    private static final long serialVersionUID = 1L;

    public WebhookVerificationException(String message, String code) {
        super(message, 0, code, null, null, null);
    }
}
