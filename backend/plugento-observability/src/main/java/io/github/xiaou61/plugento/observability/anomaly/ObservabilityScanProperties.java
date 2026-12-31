package io.github.xiaou61.plugento.observability.anomaly;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 运行异常巡检配置（ADR-0089）：扫描周期与单轮上限。 */
@Component
@ConfigurationProperties(prefix = "plugento.observability")
public class ObservabilityScanProperties {

    private Duration anomalyScanInterval = Duration.ofMinutes(5);
    private int anomalyScanBatch = 200;

    public Duration getAnomalyScanInterval() {
        return anomalyScanInterval;
    }

    public void setAnomalyScanInterval(Duration anomalyScanInterval) {
        this.anomalyScanInterval = anomalyScanInterval == null || anomalyScanInterval.isNegative()
                || anomalyScanInterval.isZero() ? Duration.ofMinutes(5) : anomalyScanInterval;
    }

    public int getAnomalyScanBatch() {
        return anomalyScanBatch;
    }

    public void setAnomalyScanBatch(int anomalyScanBatch) {
        this.anomalyScanBatch = Math.max(1, Math.min(1000, anomalyScanBatch));
    }
}
