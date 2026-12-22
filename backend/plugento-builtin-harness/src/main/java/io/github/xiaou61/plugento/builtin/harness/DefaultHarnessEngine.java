package io.github.xiaou61.plugento.builtin.harness;

import io.github.xiaou61.plugento.common.util.TokenEstimates;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEngine;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEvent;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEventSink;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRequest;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRun;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 默认 Harness：纯 Java 薄循环（最多 20 步）。
 * 模型请求工具时依次经内核 ToolGateway 执行并把结果回填给模型；模型不再请求工具时产出最终回答。
 * 每一步发送模型前按 contextWindow 的 80% 重新裁剪完整消息列表（包含工具结果），避免多轮工具调用超出窗口。
 */
public class DefaultHarnessEngine implements HarnessEngine {

    private static final int MAX_STEPS = 20;

    @Override
    public HarnessRun start(HarnessRequest request, HarnessEventSink sink) {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        Thread.ofVirtual().name("plugento-harness-" + request.runId()).start(() -> {
            if (cancelled.get()) {
                return;
            }
            try {
                runLoop(request, sink, cancelled);
            } catch (RuntimeException e) {
                if (!cancelled.get()) {
                    String message = e.getMessage();
                    sink.emit(new HarnessEvent.RunFailed(
                            message == null || message.isBlank() ? e.getClass().getSimpleName() : message));
                }
            }
        });
        return new HarnessRun() {
            @Override
            public void resume(boolean approved) {
                // 人工确认由内核 ToolGateway 的等待/恢复处理
            }

            @Override
            public void cancel() {
                cancelled.set(true);
            }
        };
    }

    private void runLoop(HarnessRequest request, HarnessEventSink sink, AtomicBoolean cancelled) {
        List<ChatMessage> baseMessages = new ArrayList<>();
        if (request.systemPrompt() != null && !request.systemPrompt().isBlank()) {
            baseMessages.add(new ChatMessage("system", request.systemPrompt()));
        }
        baseMessages.addAll(request.messages());

        List<ChatMessage> loopMessages = new ArrayList<>();
        for (int step = 0; step < MAX_STEPS; step++) {
            if (cancelled.get()) {
                return;
            }
            List<ChatMessage> allMessages = new ArrayList<>(baseMessages);
            allMessages.addAll(loopMessages);
            allMessages = fitMessages(allMessages, request.contextWindow());
            ModelRequest modelRequest = new ModelRequest(
                    request.modelProfileId(),
                    request.workspaceId(),
                    request.runId(),
                    allMessages,
                    request.tools());

            StringBuilder stepText = new StringBuilder();
            List<ToolCall> toolCalls = new ArrayList<>();
            request.modelGateway().stream(modelRequest, chunk -> {
                if (cancelled.get()) {
                    return;
                }
                if (chunk.textDelta() != null && !chunk.textDelta().isEmpty()) {
                    stepText.append(chunk.textDelta());
                    sink.emit(new HarnessEvent.TextDelta(chunk.textDelta()));
                }
                if (!chunk.toolCalls().isEmpty()) {
                    toolCalls.addAll(chunk.toolCalls());
                }
                if (chunk.done()) {
                    int prompt = chunk.promptTokens() == null ? 0 : chunk.promptTokens();
                    int completion = chunk.completionTokens() == null ? 0 : chunk.completionTokens();
                    sink.emit(new HarnessEvent.Usage(prompt, completion));
                }
            });
            if (cancelled.get()) {
                return;
            }
            if (toolCalls.isEmpty()) {
                String text = stepText.toString();
                sink.emit(new HarnessEvent.MessageDone(text));
                sink.emit(new HarnessEvent.RunCompleted(text));
                return;
            }
            loopMessages.add(new ChatMessage("assistant", stepText.toString(), toolCalls, null));
            for (ToolCall call : toolCalls) {
                if (cancelled.get()) {
                    return;
                }
                sink.emit(new HarnessEvent.ToolRequested(call.id(), call.name(), call.argumentsJson()));
                ToolResult result;
                try {
                    result = request.toolGateway().invoke(request.runId(), request.workspaceId(), call);
                } catch (RuntimeException e) {
                    sink.emit(new HarnessEvent.ToolFinished(call.id(), true, e.getMessage()));
                    throw e;
                }
                if (cancelled.get()) {
                    sink.emit(new HarnessEvent.ToolFinished(call.id(), true, "已取消"));
                    return;
                }
                String content = result == null ? "" : result.content();
                boolean error = result != null && result.error();
                if (request.contextWindow() > 0) {
                    int maxToolTokens = Math.max(200, (int) (request.contextWindow() * 0.8 / 4));
                    content = TokenEstimates.truncateToTokens(content, maxToolTokens);
                }
                sink.emit(new HarnessEvent.ToolFinished(call.id(), error, content));
                loopMessages.add(new ChatMessage("tool", content, List.of(), call.id()));
            }
        }
        sink.emit(new HarnessEvent.RunFailed("超过最大步数 " + MAX_STEPS));
    }

    /** 每步模型调用前裁剪：保留 system 消息与最新消息，超预算时从最旧的非 system 消息开始丢弃。 */
    static List<ChatMessage> fitMessages(List<ChatMessage> messages, int contextWindow) {
        if (contextWindow <= 0 || messages == null || messages.isEmpty()) {
            return messages == null ? List.of() : messages;
        }
        int budget = Math.max(512, (int) Math.floor(contextWindow * 0.8));
        int total = 0;
        for (ChatMessage message : messages) {
            total += messageTokens(message);
        }
        if (total <= budget) {
            return messages;
        }
        int systemCount = 0;
        while (systemCount < messages.size() && "system".equals(messages.get(systemCount).role())) {
            systemCount++;
        }
        List<ChatMessage> head = new ArrayList<>(messages.subList(0, systemCount));
        int fixed = 0;
        for (ChatMessage message : head) {
            fixed += messageTokens(message);
        }
        if (systemCount >= messages.size()) {
            return messages;
        }
        int remaining = Math.max(64, budget - fixed);
        int lastIndex = messages.size() - 1;
        ChatMessage newest = messages.get(lastIndex);
        ChatMessage pairedAssistant = null;
        if ("tool".equals(newest.role()) && lastIndex - 1 >= systemCount) {
            ChatMessage candidate = messages.get(lastIndex - 1);
            if ("assistant".equals(candidate.role()) && candidate.toolCalls() != null
                    && !candidate.toolCalls().isEmpty()) {
                String content = TokenEstimates.truncateToTokens(candidate.content(), 120);
                pairedAssistant = new ChatMessage("assistant", content, candidate.toolCalls(), null);
            }
        }
        int pairTokens = pairedAssistant == null ? 0 : messageTokens(pairedAssistant);
        int remainingForNewest = Math.max(32, remaining - pairTokens);
        int newestTokens = messageTokens(newest);
        if (newestTokens > remainingForNewest) {
            String content = TokenEstimates.truncateToTokens(newest.content(), Math.max(16, remainingForNewest));
            newest = new ChatMessage(newest.role(), content, newest.toolCalls(), newest.toolCallId());
            newestTokens = messageTokens(newest);
        }
        Deque<ChatMessage> tail = new ArrayDeque<>();
        tail.addFirst(newest);
        int used = newestTokens;
        int olderStart = lastIndex - 1;
        if (pairedAssistant != null) {
            tail.addFirst(pairedAssistant);
            used += pairTokens;
            olderStart = lastIndex - 2;
        }
        for (int i = olderStart; i >= systemCount; i--) {
            ChatMessage message = messages.get(i);
            int tokens = messageTokens(message);
            if (used + tokens > remaining) {
                break;
            }
            tail.addFirst(message);
            used += tokens;
        }
        while (!tail.isEmpty() && "tool".equals(tail.peekFirst().role())) {
            tail.removeFirst();
        }
        List<ChatMessage> out = new ArrayList<>(head);
        out.addAll(tail);
        return out;
    }

    private static int messageTokens(ChatMessage message) {
        if (message == null) {
            return 0;
        }
        int content = TokenEstimates.estimate(message.content());
        int calls = 0;
        if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
            int callTokens = 0;
            for (ToolCall call : message.toolCalls()) {
                callTokens += TokenEstimates.estimate(String.valueOf(call.name()))
                        + TokenEstimates.estimate(String.valueOf(call.argumentsJson())) + 4;
            }
            calls = callTokens;
        }
        return content + calls + 8;
    }
}
