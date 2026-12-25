package im.onecloud.onesdk;

import java.util.List;
import java.util.Map;

/** 401 · 403 — 키가 없거나 틀렸거나 폐기됨, 또는 키 종류가 맞지 않음. 재시도하지 않는다. */
public class AuthenticationException extends OneMessageException {
    private static final long serialVersionUID = 1L;

    public AuthenticationException(String message, int status, String code, String requestId,
                                   List<Map<String, Object>> details) {
        super(message, status, code, requestId, details, null);
    }
}
