package io.github.xiaou61.plugento.builtin.harness;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DefaultHarnessEngineTrimTest {

    @Test
    @DisplayName("每步模型调用前按上下文窗口裁剪旧消息，保留 system、工具调用对与最新工具结果")
    void trimsOldMessagesAndKeepsLatestToolResult() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage("system", "你是助手"));
        messages.add(new ChatMessage("user", "旧请求".repeat(500)));
        messages.add(new ChatMessage("assistant", "旧回答".repeat(500)));
        messages.add(new ChatMessage("assistant", "调用工具".repeat(300),
                List.of(new ToolCall("c1", "knowledge_search", "{\"query\":\"A002\"}")), null));
        messages.add(new ChatMessage("tool", "工具结果".repeat(500), List.of(), "c1"));
        List<ChatMessage> trimmed = DefaultHarnessEngine.fitMessages(messages, 1024);
        assertThat(trimmed.get(0).role()).isEqualTo("system");
        assertThat(trimmed.get(trimmed.size() - 1).role()).isEqualTo("tool");
        assertThat(trimmed.get(trimmed.size() - 2).role()).isEqualTo("assistant");
        assertThat(trimmed.size()).isLessThan(messages.size());
    }

    @Test
    @DisplayName("并行工具调用时成组保留 assistant 与全部 tool 结果，不留下孤立 tool 消息")
    void keepsParallelToolCallGroupValid() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage("system", "你是助手"));
        messages.add(new ChatMessage("user", "帮我查两个东西"));
        messages.add(new ChatMessage("assistant", "", List.of(
                new ToolCall("c1", "tool_a", "{}"), new ToolCall("c2", "tool_b", "{}")), null));
        messages.add(new ChatMessage("tool", "结果一".repeat(800), List.of(), "c1"));
        messages.add(new ChatMessage("tool", "结果二".repeat(800), List.of(), "c2"));
        List<ChatMessage> trimmed = DefaultHarnessEngine.fitMessages(messages, 1024);
        assertThat(trimmed.get(0).role()).isEqualTo("system");
        assertThat(trimmed.get(trimmed.size() - 3).role()).isEqualTo("assistant");
        assertThat(trimmed.get(trimmed.size() - 3).toolCalls()).hasSize(2);
        assertThat(trimmed.get(trimmed.size() - 2).role()).isEqualTo("tool");
        assertThat(trimmed.get(trimmed.size() - 2).toolCallId()).isEqualTo("c1");
        assertThat(trimmed.get(trimmed.size() - 1).role()).isEqualTo("tool");
        assertThat(trimmed.get(trimmed.size() - 1).toolCallId()).isEqualTo("c2");
    }

    @Test
    @DisplayName("最新消息超过预算时仍保留最新用户消息而不是只剩 system")
    void keepsNewestUserMessageWhenOverBudget() {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage("system", "你是助手"));
        messages.add(new ChatMessage("user", "长问题".repeat(2000)));
        List<ChatMessage> trimmed = DefaultHarnessEngine.fitMessages(messages, 1024);
        assertThat(trimmed.get(0).role()).isEqualTo("system");
        assertThat(trimmed.get(trimmed.size() - 1).role()).isEqualTo("user");
        assertThat(trimmed.get(trimmed.size() - 1).content()).isNotBlank();
    }

    @Test
    @DisplayName("预算足够时不改动消息列表")
    void keepsMessagesWhenWithinBudget() {
        List<ChatMessage> messages = List.of(
                new ChatMessage("system", "你是助手"),
                new ChatMessage("user", "你好"));
        assertThat(DefaultHarnessEngine.fitMessages(messages, 128000)).isEqualTo(messages);
    }
}
