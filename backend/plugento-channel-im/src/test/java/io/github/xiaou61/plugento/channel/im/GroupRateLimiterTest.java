package io.github.xiaou61.plugento.channel.im;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.channel.GroupRateLimiter;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GroupRateLimiterTest {

    @Test
    @DisplayName("群聊限流：按 key 滑动窗口计数，窗口滑过后放行，0 表示关闭")
    void enforcesSlidingWindow() {
        AtomicLong now = new AtomicLong(1_000_000L);
        GroupRateLimiter limiter = new GroupRateLimiter(now::get);
        assertThat(limiter.tryAcquire("g1", 2)).isTrue();
        assertThat(limiter.tryAcquire("g1", 2)).isTrue();
        assertThat(limiter.tryAcquire("g1", 2)).isFalse();
        assertThat(limiter.tryAcquire("g2", 2)).isTrue();
        assertThat(limiter.tryAcquire("g1", 0)).isTrue();
        now.addAndGet(61_000L);
        assertThat(limiter.tryAcquire("g1", 2)).isTrue();
    }
}
