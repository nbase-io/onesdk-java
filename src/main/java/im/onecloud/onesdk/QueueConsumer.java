package im.onecloud.onesdk;

/** 큐 받기. {@link MessageQueue#consume} 이 돌려준다. */
public interface QueueConsumer extends AutoCloseable {
    /** 새 메시지를 그만 받고, 처리 중인 것이 끝날 때까지 기다린다. 처리 함수 안에서 부르지 마세요(자기를 기다리게 됩니다). */
    void stop();

    /** {@link #stop()} 과 같다. */
    @Override
    default void close() {
        stop();
    }
}
