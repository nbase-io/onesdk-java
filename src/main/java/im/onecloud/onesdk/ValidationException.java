package im.onecloud.onesdk;

import java.util.List;
import java.util.Map;

/** 400 · 422 — 요청이 계약과 맞지 않거나 처리할 수 없음({@link #getDetails()} 에 필드별 오류). 재시도하지 않는다. */
public class ValidationException extends OneMessageException {
    private static final long serialVersionUID = 1L;

    public ValidationException(String message, int status, String code, String requestId,
                               List<Map<String, Object>> details) {
        super(message, status, code, requestId, details, null);
    }
}
