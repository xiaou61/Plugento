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
        WebhookRateLimiter limiter = new WebhookRateLimiter(2, now::get);

        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isTrue();
        assertThat(limiter.tryAcquire(1L)).isFalse();
        assertThat(limiter.tryAcquire(2L)).isTrue();

        now.addAndGet(60_000L);
        assertThat(limiter.tryAcquire(1L)).isTrue();
    }

    @Test
    @DisplayName("limit<=0 时关闭限流")
    void disabledWhenLimitIsNotPositive() {
        WebhookRateLimiter limiter = new WebhookRateLimiter(0, () -> 1L);
        for (int i = 0; i < 100; i++) {
            assertThat(limiter.tryAcquire(1L)).isTrue();
        }
    }
}
