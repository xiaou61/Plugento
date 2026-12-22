package io.github.xiaou61.plugento.kernel.application;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/** Webhook 公开入口的按触发器固定窗口限流（单实例内存计数；多实例部署时每实例各自计数）。 */
@Component
public class WebhookRateLimiter {

    private static final long WINDOW_MILLIS = 60_000L;

    private static final class Window {
        long windowStart;
        int count;
    }

    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, Window> windows = new ConcurrentHashMap<>();

    public WebhookRateLimiter() {
        this(System::currentTimeMillis);
    }

    WebhookRateLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** limitPerMinute <= 0 表示关闭限流；上限来自平台设置 webhook.rateLimitPerMin。 */
    public boolean tryAcquire(long triggerId, int limitPerMinute) {
        if (limitPerMinute <= 0) {
            return true;
        }
        long now = clock.getAsLong();
        Window window = windows.computeIfAbsent(triggerId, id -> new Window());
        synchronized (window) {
            if (now - window.windowStart >= WINDOW_MILLIS) {
                window.windowStart = now;
                window.count = 0;
            }
            if (window.count >= limitPerMinute) {
                return false;
            }
            window.count++;
            return true;
        }
    }
}
