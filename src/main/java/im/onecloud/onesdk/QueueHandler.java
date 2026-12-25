package im.onecloud.onesdk;

/** 메시지 처리 함수. 정상으로 끝나면 완료, 예외를 던지면 잠시 뒤 다시 받는다. */
@FunctionalInterface
public interface QueueHandler {
    void handle(QueueMessage message) throws Exception;
}
