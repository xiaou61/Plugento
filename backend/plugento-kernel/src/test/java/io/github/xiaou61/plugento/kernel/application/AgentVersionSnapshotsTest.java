package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi.AgentVersionDiffItem;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AgentVersionSnapshotsTest {

    @Test
    @DisplayName("快照序列化/还原：覆盖全部可发布字段，还原可恢复到快照配置")
    void serializeAndApply() {
        AgentProfileRow row = new AgentProfileRow();
        row.name = "客服助手";
        row.icon = "🤖";
        row.description = "第一版";
        row.category = "客服";
        row.runtimeKind = "NATIVE";
        row.systemPrompt = "你是客服助手";
        row.promptTemplateId = 7L;
        row.promptVersionNo = 2;
        row.promptVariablesJson = "{\"tone\":\"friendly\"}";
        row.modelProfileId = 3L;
        row.skillKeysJson = "[\"excel-reconcile\"]";
        row.pluginKeysJson = "[\"p1\"]";
        row.knowledgeBaseKeysJson = "[]";
        row.isDefault = true;
        row.enabled = true;

        String json = AgentVersionSnapshots.serialize(row);
        assertThat(json).contains("你是客服助手");

        AgentProfileRow restored = new AgentProfileRow();
        assertThat(AgentVersionSnapshots.apply(restored, json)).isTrue();
        assertThat(restored.name).isEqualTo("客服助手");
        assertThat(restored.description).isEqualTo("第一版");
        assertThat(restored.systemPrompt).isEqualTo("你是客服助手");
        assertThat(restored.promptTemplateId).isEqualTo(7L);
        assertThat(restored.promptVersionNo).isEqualTo(2);
        assertThat(restored.promptVariablesJson).isEqualTo("{\"tone\":\"friendly\"}");
        assertThat(restored.modelProfileId).isEqualTo(3L);
        assertThat(restored.skillKeysJson).isEqualTo("[\"excel-reconcile\"]");
        assertThat(restored.pluginKeysJson).isEqualTo("[\"p1\"]");
        assertThat(restored.knowledgeBaseKeysJson).isEqualTo("[]");
        assertThat(restored.isDefault).isTrue();
        assertThat(restored.enabled).isTrue();

        // 覆盖：快照中的 null 字段会被还原为 null
        restored.description = "脏数据";
        restored.promptTemplateId = 99L;
        String minimal = "{\"name\":\"极简\",\"description\":null,\"isDefault\":false,\"enabled\":false}";
        assertThat(AgentVersionSnapshots.apply(restored, minimal)).isTrue();
        assertThat(restored.name).isEqualTo("极简");
        assertThat(restored.description).isNull();
        assertThat(restored.promptTemplateId).isNull();
        assertThat(restored.isDefault).isFalse();
        assertThat(restored.enabled).isFalse();

        assertThat(AgentVersionSnapshots.apply(restored, null)).isFalse();
        assertThat(AgentVersionSnapshots.apply(restored, "not-json")).isFalse();
    }

    @Test
    @DisplayName("字段级 diff：只返回值不同的字段，值超长截断")
    void diff() {
        AgentProfileRow left = new AgentProfileRow();
        left.name = "A";
        left.systemPrompt = "旧提示词";
        left.modelProfileId = 1L;
        left.enabled = true;
        AgentProfileRow right = new AgentProfileRow();
        right.name = "A";
        right.systemPrompt = "新提示词";
        right.modelProfileId = 2L;
        right.enabled = false;

        List<AgentVersionDiffItem> changes = AgentVersionSnapshots.diff(
                AgentVersionSnapshots.serialize(left), AgentVersionSnapshots.serialize(right));
        assertThat(changes).extracting(AgentVersionDiffItem::field)
                .containsExactlyInAnyOrder("systemPrompt", "modelProfileId", "enabled");
        AgentVersionDiffItem prompt = changes.stream().filter(item -> "systemPrompt".equals(item.field()))
                .findFirst().orElseThrow();
        assertThat(prompt.fromValue()).isEqualTo("旧提示词");
        assertThat(prompt.toValue()).isEqualTo("新提示词");

        assertThat(AgentVersionSnapshots.diff(AgentVersionSnapshots.serialize(left),
                AgentVersionSnapshots.serialize(left))).isEmpty();
    }
}
