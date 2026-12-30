package io.github.xiaou61.plugento.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EmbedRateLimiterTest {

    @Test
    @DisplayName("固定窗口限流：窗口内超限拒绝、跨窗口重置、不同访客互不影响")
    void fixedWindow() {
        EmbedRateLimiter limiter = new EmbedRateLimiter(2);
        long now = 1_750_000_000_000L;
        assertThat(limiter.tryAcquire("embed:1:v1", now)).isTrue();
        assertThat(limiter.tryAcquire("embed:1:v1", now + 1_000)).isTrue();
        assertThat(limiter.tryAcquire("embed:1:v1", now + 2_000)).isFalse();
        assertThat(limiter.tryAcquire("embed:1:v2", now + 2_000)).isTrue();
        assertThat(limiter.tryAcquire("embed:1:v1", now + 60_000)).isTrue();
    }
}
