package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebhookRateLimiterTest {

    @Test
    @DisplayName("按触发器固定窗口限流，窗口滚动后恢复")
    void limitsPerTriggerPerWindow() {
        AtomicLong now = new AtomicLong(1_000_000L);
        WebhookRateLimiter limiter = new WebhookRateLimiter(now::get);

        assertThat(limiter.tryAcquire(1L, 2)).isTrue();
        assertThat(limiter.tryAcquire(1L, 2)).isTrue();
        assertThat(limiter.tryAcquire(1L, 2)).isFalse();
        assertThat(limiter.tryAcquire(2L, 2)).isTrue();

        now.addAndGet(60_000L);
        assertThat(limiter.tryAcquire(1L, 2)).isTrue();
    }

    @Test
    @DisplayName("limit<=0 时关闭限流")
    void disabledWhenLimitIsNotPositive() {
        WebhookRateLimiter limiter = new WebhookRateLimiter(() -> 1L);
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.tryAcquire(1L, 0)).isTrue();
        }
    }
}
