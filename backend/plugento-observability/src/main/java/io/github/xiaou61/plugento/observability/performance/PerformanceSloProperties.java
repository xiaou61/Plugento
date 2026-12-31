package io.github.xiaou61.plugento.observability.performance;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 性能可观测的 SLO 阈值（ADR-0094）：对齐 SLO v1（ADR-0078）并补充 TTFT/模型延迟。 */
@Component
@ConfigurationProperties(prefix = "plugento.observability.slo")
public class PerformanceSloProperties {

    private double runP95DurationMs = 30_000;
    private double runFailureRatePercent = 1.0;
    private double runP95TtftMs = 5_000;
    private double modelP95LatencyMs = 20_000;

    public double getRunP95DurationMs() {
        return runP95DurationMs;
    }

    public void setRunP95DurationMs(double runP95DurationMs) {
        this.runP95DurationMs = Math.max(0, runP95DurationMs);
    }

    public double getRunFailureRatePercent() {
        return runFailureRatePercent;
    }

    public void setRunFailureRatePercent(double runFailureRatePercent) {
        this.runFailureRatePercent = Math.max(0, runFailureRatePercent);
    }

    public double getRunP95TtftMs() {
        return runP95TtftMs;
    }

    public void setRunP95TtftMs(double runP95TtftMs) {
        this.runP95TtftMs = Math.max(0, runP95TtftMs);
    }

    public double getModelP95LatencyMs() {
        return modelP95LatencyMs;
    }

    public void setModelP95LatencyMs(double modelP95LatencyMs) {
        this.modelP95LatencyMs = Math.max(0, modelP95LatencyMs);
    }
}
