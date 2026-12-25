package im.onecloud.onesdk;

import java.time.Duration;

/** {@link MessageQueue#consume(String, QueueHandler, QueueConsumeOptions)} 설정. */
public final class QueueConsumeOptions {
    int prefetch = 10;
    long retryDelayMillis = 1_000;

    /** 동시에 처리할 메시지 수(기본 10). */
    public QueueConsumeOptions prefetch(int prefetch) {
        this.prefetch = (int) QueueCheck.range(prefetch, "prefetch", 1, 65_535);
        return this;
    }

    /** 처리 함수가 실패했을 때 큐에 되돌려 놓기 전에 쉬는 시간(기본 1초). */
    public QueueConsumeOptions retryDelay(Duration delay) {
        this.retryDelayMillis = QueueCheck.millis(delay, "retryDelay", 0, 3_600_000);
        return this;
    }
}
