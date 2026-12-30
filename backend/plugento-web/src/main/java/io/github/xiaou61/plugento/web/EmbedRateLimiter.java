package io.github.xiaou61.plugento.web;

import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** 嵌入对话公开入口的单实例内存固定窗口限流（默认每访客每分钟 30 条，ADR-0085）。 */
@Component
public class EmbedRateLimiter {

    public static final int DEFAULT_LIMIT_PER_MINUTE = 30;
    private static final long WINDOW_MS = 60_000L;
    private static final int CLEANUP_THRESHOLD = 10_000;

    private final int limitPerMinute;
    private final ConcurrentHashMap<String, long[]> windows = new ConcurrentHashMap<>();

    public EmbedRateLimiter() {
        this(DEFAULT_LIMIT_PER_MINUTE);
    }

    public EmbedRateLimiter(int limitPerMinute) {
        this.limitPerMinute = Math.max(1, limitPerMinute);
    }

    /** 尝试消耗一次配额；窗口内超过上限返回 false。 */
    public boolean tryAcquire(String key, long nowMillis) {
        long windowStart = Math.floorDiv(nowMillis, WINDOW_MS) * WINDOW_MS;
        if (windows.size() > CLEANUP_THRESHOLD) {
            windows.entrySet().removeIf(entry -> entry.getValue()[0] < windowStart - WINDOW_MS);
        }
        long[] state = windows.compute(key, (ignored, current) -> {
            if (current == null || current[0] != windowStart) {
                return new long[] {windowStart, 1L};
            }
            current[1] = current[1] + 1L;
            return current;
        });
        return state[1] <= limitPerMinute;
    }

    public int limitPerMinute() {
        return limitPerMinute;
    }
}
