package io.github.xiaou61.plugento.kernel.slot;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SlotRegistryWorkspaceTest {

    @Test
    @DisplayName("工作区槽位绑定仅影响该工作区，全局重新登记后清理工作区覆盖")
    void workspaceBindingIsIsolated() {
        SlotRegistry registry = new SlotRegistry();
        Runnable global = () -> { };
        Runnable workspaceTwo = () -> { };
        Runnable replacement = () -> { };
        registry.register(SlotType.MODEL_PROVIDER, "global-model", Runnable.class, global);
        registry.offer(SlotType.MODEL_PROVIDER, "ws2-model", Runnable.class, workspaceTwo);
        registry.bindWorkspace(SlotType.MODEL_PROVIDER, 2L, "ws2-model");

        assertThat(registry.get(SlotType.MODEL_PROVIDER, Runnable.class)).isSameAs(global);
        assertThat(registry.get(SlotType.MODEL_PROVIDER, Runnable.class, 1L)).isSameAs(global);
        assertThat(registry.get(SlotType.MODEL_PROVIDER, Runnable.class, 2L)).isSameAs(workspaceTwo);
        assertThat(registry.activeExtension(SlotType.MODEL_PROVIDER, 1L)).contains("global-model");
        assertThat(registry.activeExtension(SlotType.MODEL_PROVIDER, 2L)).contains("ws2-model");

        registry.register(SlotType.MODEL_PROVIDER, "replacement", Runnable.class, replacement);
        assertThat(registry.get(SlotType.MODEL_PROVIDER, Runnable.class, 2L)).isSameAs(replacement);
    }
}
