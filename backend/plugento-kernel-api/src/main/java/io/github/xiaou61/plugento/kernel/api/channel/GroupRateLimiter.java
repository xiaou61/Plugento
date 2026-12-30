package io.github.xiaou61.plugento.kernel.api.channel;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * 群聊入站消息限流（ADR-0086）：按 key（渠道 + 群会话）统计最近 60 秒消息数，超限拒绝。
 * 单实例内存窗口（部署拓扑为单实例，ADR-0072）；多实例部署时改为共享计数即可。
 */
public final class GroupRateLimiter {

    private static final long WINDOW_MS = 60_000L;

    private final LongSupplier clock;
    private final Map<String, Deque<Long>> windows = new HashMap<>();

    public GroupRateLimiter() {
        this(System::currentTimeMillis);
    }

    public GroupRateLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** limitPerMinute<=0 表示关闭限流。 */
    public synchronized boolean tryAcquire(String key, int limitPerMinute) {
        if (limitPerMinute <= 0 || key == null || key.isBlank()) {
            return true;
        }
        long now = clock.getAsLong();
        Deque<Long> window = windows.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MS) {
            window.pollFirst();
        }
        if (window.size() >= limitPerMinute) {
            return false;
        }
        window.addLast(now);
        return true;
    }

    public synchronized void reset(String key) {
        windows.remove(key);
    }
}
