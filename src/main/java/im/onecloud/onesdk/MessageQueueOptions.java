package im.onecloud.onesdk;

import java.time.Duration;
import java.util.logging.Logger;

/** {@link MessageQueue#connect(String, MessageQueueOptions)} 설정. */
public final class MessageQueueOptions {
    String name = "onesdk-java";
    int timeoutMillis = 10_000;
    long maxReconnectDelayMillis = 5_000;
    Logger logger = Logger.getLogger("im.onecloud.onesdk");

    /** 콘솔의 "접속한 앱" 목록에 보일 이름(기본 {@code onesdk-java}). */
    public MessageQueueOptions name(String name) {
        if (name == null) throw MessageQueueException.invalid("name 이 필요합니다(null)");
        this.name = name;
        return this;
    }

    /** 접속 · 재접속 · 저장 확인을 기다리는 시간(기본 10초). */
    public MessageQueueOptions timeout(Duration timeout) {
        this.timeoutMillis = (int) QueueCheck.millis(timeout, "timeout", 1, 600_000);
        return this;
    }

    /** 재접속 간격 상한(기본 5초). */
    public MessageQueueOptions maxReconnectDelay(Duration delay) {
        this.maxReconnectDelayMillis = QueueCheck.millis(delay, "maxReconnectDelay", 1, 3_600_000);
        return this;
    }

    /** 재접속 · 처리 실패 로그(기본 {@code im.onecloud.onesdk}). */
    public MessageQueueOptions logger(Logger logger) {
        if (logger == null) throw MessageQueueException.invalid("logger 가 필요합니다(null)");
        this.logger = logger;
        return this;
    }
}
