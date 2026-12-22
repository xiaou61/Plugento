package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.TokenEstimates;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统一上下文预算：输入窗口取 llm_profiles.context_window 的 80%（留余量给输出与工具），
 * 系统提示词/工具 schema/最新用户消息优先保留，其余旧历史从最旧开始丢弃。
 */
public final class ContextBudget {

    public static final int DEFAULT_CONTEXT_WINDOW = 128000;
    private static final double INPUT_BUDGET_RATIO = 0.8;

    public record Fit(List<ChatMessage> history, int droppedMessages, int contextWindow,
            int inputBudgetTokens, int fixedTokens, int historyTokens) {
        public Map<String, Object> attributes() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("contextWindow", contextWindow);
            out.put("inputBudgetTokens", inputBudgetTokens);
            out.put("fixedTokens", fixedTokens);
            out.put("historyTokens", historyTokens);
            out.put("historyMessagesKept", history.size());
            out.put("historyMessagesDropped", droppedMessages);
            return out;
        }
    }

    private ContextBudget() {}

    public static int normalizeWindow(Integer contextWindow) {
        return contextWindow == null || contextWindow < 1024 ? DEFAULT_CONTEXT_WINDOW : contextWindow;
    }

    public static Fit fitHistory(List<ChatMessage> history, String systemPrompt, List<ToolDescriptor> tools,
            int contextWindow) {
        int window = normalizeWindow(contextWindow);
        int inputBudget = Math.max(512, (int) Math.floor(window * INPUT_BUDGET_RATIO));
        int fixedTokens = TokenEstimates.estimate(systemPrompt) + estimateTools(tools) + 32;
        int remaining = Math.max(64, inputBudget - fixedTokens);
        List<ChatMessage> input = history == null ? List.of() : history;
        if (input.isEmpty()) {
            return new Fit(List.of(), 0, window, inputBudget, fixedTokens, 0);
        }
        Deque<ChatMessage> kept = new ArrayDeque<>();
        int used = 0;
        ChatMessage newest = input.get(input.size() - 1);
        int newestTokens = messageTokens(newest);
        if (newestTokens > remaining) {
            String content = TokenEstimates.truncateToTokens(newest.content(), Math.max(16, remaining));
            newest = new ChatMessage(newest.role(), content, newest.toolCalls(), newest.toolCallId());
            newestTokens = messageTokens(newest);
        }
        kept.addFirst(newest);
        used += newestTokens;
        int dropped = 0;
        for (int i = input.size() - 2; i >= 0; i--) {
            ChatMessage message = input.get(i);
            int tokens = messageTokens(message);
            if (used + tokens > remaining) {
                dropped = i + 1;
                break;
            }
            kept.addFirst(message);
            used += tokens;
        }
        return new Fit(List.copyOf(kept), dropped, window, inputBudget, fixedTokens, used);
    }

    static int messageTokens(ChatMessage message) {
        if (message == null) {
            return 0;
        }
        int content = TokenEstimates.estimate(message.content());
        int calls = message.toolCalls() == null || message.toolCalls().isEmpty()
                ? 0 : TokenEstimates.estimate(Json.stringify(message.toolCalls()));
        return content + calls + 8;
    }

    private static int estimateTools(List<ToolDescriptor> tools) {
        if (tools == null || tools.isEmpty()) {
            return 0;
        }
        return TokenEstimates.estimate(Json.stringify(tools));
    }
}
