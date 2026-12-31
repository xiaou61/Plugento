package io.github.xiaou61.plugento.eval.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 在线抽样评测定时调度配置（ADR-0106）：扫描周期与单轮最多扫描的 Run 数。 */
@Component
@ConfigurationProperties(prefix = "plugento.eval")
public class EvalOnlineProperties {

    private Duration onlineScanInterval = Duration.ofMinutes(5);
    private int onlineScanBatch = 100;

    public Duration getOnlineScanInterval() {
        return onlineScanInterval;
    }

    public void setOnlineScanInterval(Duration onlineScanInterval) {
        this.onlineScanInterval = onlineScanInterval == null || onlineScanInterval.isNegative()
                || onlineScanInterval.isZero() ? Duration.ofMinutes(5) : onlineScanInterval;
    }

    public int getOnlineScanBatch() {
        return onlineScanBatch;
    }

    public void setOnlineScanBatch(int onlineScanBatch) {
        this.onlineScanBatch = Math.max(1, Math.min(1000, onlineScanBatch));
    }
}
