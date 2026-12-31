package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.admin.CapacityApi.WorkspaceCapacityView;
import io.github.xiaou61.plugento.kernel.api.chat.QuotaExceededException;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.cluster.ClusterLock;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CapacityServiceTest {

    private static Map<String, Object> enabledSettings(int maxActive, int maxQueued) {
        return Map.of(
                "capacity.backpressureEnabled", true,
                "capacity.maxActiveRunsPerWorkspace", maxActive,
                "capacity.maxQueuedRunsPerWorkspace", maxQueued);
    }

    private static Map<String, Object> counts(long active, long pending, long running, long waiting, long queued) {
        return Map.of("active", active, "pending", pending, "running", running, "waiting", waiting, "queued", queued);
    }

    @Test
    @DisplayName("背压关闭时零行为：准入直接放行，状态按默认上限计算但 saturated=false")
    void disabledIsNoop() {
        RunMapper runMapper = mock(RunMapper.class);
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        when(settings.effectiveValues(1L)).thenReturn(Map.of("capacity.backpressureEnabled", false));
        when(runMapper.countCapacityByWorkspace(1L)).thenReturn(counts(50, 10, 30, 10, 0));
        CapacityService service = new CapacityService(runMapper, settings, new ClusterLock(""));
        service.assertCanStartRun(1L, false);
        service.assertCanStartRun(1L, true);
        WorkspaceCapacityView view = service.status(1L);
        assertThat(view.backpressureEnabled()).isFalse();
        assertThat(view.maxActiveRunsPerWorkspace()).isEqualTo(20);
        assertThat(view.maxQueuedRunsPerWorkspace()).isEqualTo(100);
        assertThat(view.activeRuns()).isEqualTo(50);
        assertThat(view.saturated()).isFalse();
        assertThat(view.queueSaturated()).isFalse();
        assertThat(view.clusterLockEnabled()).isFalse();
    }

    @Test
    @DisplayName("活跃 Run 达到上限拒绝新 Run 并计数；排队达到上限拒绝入队；排队上限 0 表示不限")
    void rejectsWhenSaturated() {
        RunMapper runMapper = mock(RunMapper.class);
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        when(settings.effectiveValues(1L)).thenReturn(enabledSettings(2, 1));
        when(runMapper.countCapacityByWorkspace(1L)).thenReturn(counts(2, 1, 1, 0, 1));
        CapacityService service = new CapacityService(runMapper, settings, new ClusterLock(""));

        assertThatThrownBy(() -> service.assertCanStartRun(1L, false))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("并发运行数已达上限（2）");
        assertThatThrownBy(() -> service.assertCanStartRun(1L, true))
                .isInstanceOf(QuotaExceededException.class)
                .hasMessageContaining("排队任务已达上限（1）");

        WorkspaceCapacityView view = service.status(1L);
        assertThat(view.saturated()).isTrue();
        assertThat(view.queueSaturated()).isTrue();
        assertThat(view.rejectedActive()).isEqualTo(1);
        assertThat(view.rejectedQueued()).isEqualTo(1);
        assertThat(view.activeRuns()).isEqualTo(2);
        assertThat(view.queuedRuns()).isEqualTo(1);

        // 排队上限 0 表示不限
        when(settings.effectiveValues(1L)).thenReturn(enabledSettings(5, 0));
        when(runMapper.countCapacityByWorkspace(1L)).thenReturn(counts(1, 1, 0, 0, 50));
        service.assertCanStartRun(1L, true);
        WorkspaceCapacityView unlimitedQueue = service.status(1L);
        assertThat(unlimitedQueue.queueSaturated()).isFalse();
    }

    @Test
    @DisplayName("未饱和时放行并正确解析字符串形式的设置值与计数")
    void admitsBelowLimit() {
        RunMapper runMapper = mock(RunMapper.class);
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        when(settings.effectiveValues(1L)).thenReturn(Map.of(
                "capacity.backpressureEnabled", "true",
                "capacity.maxActiveRunsPerWorkspace", "3",
                "capacity.maxQueuedRunsPerWorkspace", "5"));
        when(runMapper.countCapacityByWorkspace(1L)).thenReturn(Map.of(
                "active", "2", "pending", "1", "running", "1", "waiting", "0", "queued", "4"));
        CapacityService service = new CapacityService(runMapper, settings, new ClusterLock(""));
        service.assertCanStartRun(1L, false);
        service.assertCanStartRun(1L, true);
        WorkspaceCapacityView view = service.status(1L);
        assertThat(view.maxActiveRunsPerWorkspace()).isEqualTo(3);
        assertThat(view.maxQueuedRunsPerWorkspace()).isEqualTo(5);
        assertThat(view.activeRuns()).isEqualTo(2);
        assertThat(view.queuedRuns()).isEqualTo(4);
        assertThat(view.saturated()).isFalse();
        assertThat(view.queueSaturated()).isFalse();
        assertThat(view.rejectedActive()).isZero();
        assertThat(view.rejectedQueued()).isZero();
    }
}
