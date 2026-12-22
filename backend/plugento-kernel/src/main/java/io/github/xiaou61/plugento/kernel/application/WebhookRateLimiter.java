package io.github.xiaou61.plugento.kernel.application;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Webhook 公开入口的按触发器固定窗口限流（单实例内存计数；多实例部署时每实例各自计数）。 */
@Component
public class WebhookRateLimiter {

    private static final long WINDOW_MILLIS = 60_000L;

    private static final class Window {
        long windowStart;
        int count;
    }

    private final int limitPerMinute;
    private final LongSupplier clock;
    private final ConcurrentHashMap<Long, Window> windows = new ConcurrentHashMap<>();

    @Autowired
    public WebhookRateLimiter(@Value("${plugento.webhook.rate-limit-per-minute:60}") int limitPerMinute) {
        this(limitPerMinute, System::currentTimeMillis);
    }

    WebhookRateLimiter(int limitPerMinute, LongSupplier clock) {
        this.limitPerMinute = limitPerMinute;
        this.clock = clock;
    }

    public boolean tryAcquire(long triggerId) {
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
