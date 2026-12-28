package io.github.xiaou61.plugento.observability.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import io.github.xiaou61.plugento.observability.metrics.RealtimeMetricsAggregator;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TraceRecorderFeatureGateTest {

    @Test
    @DisplayName("features.observability 关闭时不入队、不累计实时指标，但 seq 仍单调递增")
    void featureDisabledSkipsRecording() {
        TraceProperties properties = new TraceProperties();
        properties.setEnabled(true);
        MemoryTraceTransport transport = new MemoryTraceTransport(20);
        PlatformSettingsApi settingsApi = mock(PlatformSettingsApi.class);
        when(settingsApi.isFeatureEnabled(anyLong(), anyString())).thenReturn(false);
        RealtimeMetricsAggregator metrics = new RealtimeMetricsAggregator();
        TraceRecorderImpl recorder = new TraceRecorderImpl(transport, properties, metrics, settingsApi);

        Instant now = Instant.now();
        recorder.recordSpan(new TraceRecorder.Span(1, 1L, 1L, "trace", "span", null, 1,
                "LLM_CALL", "LLM_CALL", "SUCCESS", null, null, 1, 2, now, now, 1L, null, null, null, null));
        recorder.recordRun(new TraceRecorder.RunSummary(1, 1L, 1L, "trace", "COMPLETED", null,
                1, 2, 1L, null, null, now, now, now, now));

        assertThat(transport.poll(20, 20)).isEmpty();
        assertThat(metrics.snapshot(1, 5, now).llmCalls()).isZero();
        assertThat(recorder.nextSeq(1L)).isEqualTo(1);
        assertThat(recorder.nextSeq(1L)).isEqualTo(2);
    }
}
