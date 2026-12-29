package io.github.xiaou61.plugento.knowledge;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/** 索引 worker 的唤醒信号（上传 / 重建后立即处理，轮询兜底）。 */
@Component
public class IndexSignal {

    private final Semaphore permits = new Semaphore(0);

    public void wake() {
        permits.release();
    }

    public void await(long timeoutMs) throws InterruptedException {
        permits.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS);
    }
}
