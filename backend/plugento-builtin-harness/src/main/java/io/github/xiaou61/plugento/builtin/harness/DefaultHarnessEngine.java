package io.github.xiaou61.plugento.builtin.harness;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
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
            // 渐进披露（ADR-0035）：每步把 tool_search/tool_describe 已展开的工具合并进本次模型请求（按 name 去重，先出现者优先）
            List<ToolDescriptor> stepTools = mergeTools(request.tools(),
                    request.toolGateway() == null
                            ? List.of()
                            : request.toolGateway().disclosedTools(request.runId(), request.workspaceId()));
            ModelRequest modelRequest = new ModelRequest(
                    request.modelProfileId(),
                    request.workspaceId(),
                    request.runId(),
                    allMessages,
                    stepTools);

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
            if (!runToolCalls(request, toolCalls, sink, cancelled, loopMessages)) {
                return;
            }
        }
        sink.emit(new HarnessEvent.RunFailed("超过最大步数 " + MAX_STEPS));
    }

    private record ToolInvocation(ToolResult result, RuntimeException error) {}

    /**
     * 同轮工具执行（ADR-0097）：连续的只读且无需确认的调用并行执行（虚拟线程），
     * 结果仍按模型给出的原始顺序回填与发事件；写操作/需确认调用保持串行执行。
     *
     * @return false 表示已取消，调用方应终止 Run
     */
    private boolean runToolCalls(HarnessRequest request, List<ToolCall> toolCalls, HarnessEventSink sink,
            AtomicBoolean cancelled, List<ChatMessage> loopMessages) {
        io.github.xiaou61.plugento.kernel.api.tool.ToolGateway gateway = request.toolGateway();
        int index = 0;
        while (index < toolCalls.size()) {
            if (cancelled.get()) {
                return false;
            }
            ToolCall first = toolCalls.get(index);
            if (gateway == null || !canRunInParallel(request, gateway, first)) {
                if (!executeSerialToolCall(request, gateway, first, sink, cancelled, loopMessages)) {
                    return false;
                }
                index++;
                continue;
            }
            int end = index + 1;
            while (end < toolCalls.size() && canRunInParallel(request, gateway, toolCalls.get(end))) {
                end++;
            }
            List<ToolCall> batch = toolCalls.subList(index, end);
            if (batch.size() == 1) {
                if (!executeSerialToolCall(request, gateway, first, sink, cancelled, loopMessages)) {
                    return false;
                }
                index = end;
                continue;
            }
            for (ToolCall call : batch) {
                sink.emit(new HarnessEvent.ToolRequested(call.id(), call.name(), call.argumentsJson()));
            }
            List<CompletableFuture<ToolInvocation>> futures = new ArrayList<>(batch.size());
            for (ToolCall call : batch) {
                futures.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        return new ToolInvocation(
                                gateway.invoke(request.runId(), request.workspaceId(), call), null);
                    } catch (RuntimeException e) {
                        return new ToolInvocation(null, e);
                    }
                }, runnable -> Thread.ofVirtual()
                        .name("plugento-tool-" + request.runId() + "-" + call.id()).start(runnable)));
            }
            List<ToolInvocation> outcomes = futures.stream().map(CompletableFuture::join).toList();
            if (cancelled.get()) {
                for (ToolCall call : batch) {
                    sink.emit(new HarnessEvent.ToolFinished(call.id(), true, "已取消"));
                }
                return false;
            }
            RuntimeException failure = null;
            for (int i = 0; i < batch.size(); i++) {
                ToolCall call = batch.get(i);
                ToolInvocation outcome = outcomes.get(i);
                if (outcome.error() != null) {
                    String message = outcome.error().getMessage();
                    sink.emit(new HarnessEvent.ToolFinished(call.id(), true, message));
                    if (failure == null) {
                        failure = outcome.error();
                    }
                    continue;
                }
                emitToolResult(request, call, outcome.result(), sink, loopMessages);
            }
            if (failure != null) {
                throw failure;
            }
            index = end;
        }
        return !cancelled.get();
    }

    private static boolean canRunInParallel(HarnessRequest request,
            io.github.xiaou61.plugento.kernel.api.tool.ToolGateway gateway, ToolCall call) {
        try {
            return gateway.canRunInParallel(request.runId(), request.workspaceId(), call);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean executeSerialToolCall(HarnessRequest request,
            io.github.xiaou61.plugento.kernel.api.tool.ToolGateway gateway, ToolCall call, HarnessEventSink sink,
            AtomicBoolean cancelled, List<ChatMessage> loopMessages) {
        sink.emit(new HarnessEvent.ToolRequested(call.id(), call.name(), call.argumentsJson()));
        ToolResult result;
        try {
            result = gateway.invoke(request.runId(), request.workspaceId(), call);
        } catch (RuntimeException e) {
            sink.emit(new HarnessEvent.ToolFinished(call.id(), true, e.getMessage()));
            throw e;
        }
        if (cancelled.get()) {
            sink.emit(new HarnessEvent.ToolFinished(call.id(), true, "已取消"));
            return false;
        }
        emitToolResult(request, call, result, sink, loopMessages);
        return true;
    }

    private static void emitToolResult(HarnessRequest request, ToolCall call, ToolResult result,
            HarnessEventSink sink, List<ChatMessage> loopMessages) {
        String content = result == null ? "" : result.content();
        boolean error = result != null && result.error();
        if (request.contextWindow() > 0) {
            int maxToolTokens = Math.max(200, (int) (request.contextWindow() * 0.8 / 4));
            content = Utils.truncateToTokens(content, maxToolTokens);
        }
        sink.emit(new HarnessEvent.ToolFinished(call.id(), error, content));
        loopMessages.add(new ChatMessage("tool", content, List.of(), call.id()));
    }

    private static List<ToolDescriptor> mergeTools(List<ToolDescriptor> base, List<ToolDescriptor> disclosed) {
        if (disclosed == null || disclosed.isEmpty()) {
            return base;
        }
        List<ToolDescriptor> merged = new ArrayList<>(base == null ? List.of() : base);
        Set<String> names = new HashSet<>();
        for (ToolDescriptor tool : merged) {
            if (tool != null && tool.name() != null) {
                names.add(tool.name());
            }
        }
        for (ToolDescriptor tool : disclosed) {
            if (tool != null && tool.name() != null && names.add(tool.name())) {
                merged.add(tool);
            }
        }
        return merged;
    }

    /**
     * 每步模型调用前裁剪：保留 system 消息与最新消息/最新工具调用组，超预算时从最旧的非 system 消息开始丢弃。
     * 并行工具调用产生的连续 tool 消息必须与前面的 assistant(toolCalls) 成组保留，否则会形成非法消息序列。
     */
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
        int blockStart = lastIndex;
        if ("tool".equals(messages.get(lastIndex).role())) {
            int firstTool = lastIndex;
            while (firstTool > systemCount && "tool".equals(messages.get(firstTool - 1).role())) {
                firstTool--;
            }
            if (firstTool > systemCount) {
                ChatMessage candidate = messages.get(firstTool - 1);
                if ("assistant".equals(candidate.role()) && candidate.toolCalls() != null
                        && !candidate.toolCalls().isEmpty()) {
                    blockStart = firstTool - 1;
                }
            }
        }
        List<ChatMessage> block = new ArrayList<>();
        for (int i = blockStart; i <= lastIndex; i++) {
            block.add(messages.get(i));
        }
        block = truncateBlock(block, remaining);
        int used = 0;
        for (ChatMessage message : block) {
            used += messageTokens(message);
        }
        Deque<ChatMessage> tail = new ArrayDeque<>(block);
        for (int i = blockStart - 1; i >= systemCount; i--) {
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

    /** 把最新消息/工具调用组压进预算：保留全部消息与 toolCalls 配对，按条均分内容 token 预算。 */
    private static List<ChatMessage> truncateBlock(List<ChatMessage> block, int budget) {
        int tokens = 0;
        int overhead = 0;
        for (ChatMessage message : block) {
            int total = messageTokens(message);
            tokens += total;
            overhead += total - Utils.estimateTokens(message.content());
        }
        if (tokens <= budget) {
            return block;
        }
        int contentBudget = Math.max(block.size() * 16, budget - overhead);
        int share = Math.max(16, contentBudget / block.size());
        List<ChatMessage> out = new ArrayList<>(block.size());
        for (ChatMessage message : block) {
            String content = message.content() == null ? "" : message.content();
            if (Utils.estimateTokens(content) > share) {
                content = Utils.truncateToTokens(content, share);
            }
            out.add(new ChatMessage(message.role(), content, message.toolCalls(), message.toolCallId()));
        }
        return out;
    }

    private static int messageTokens(ChatMessage message) {
        if (message == null) {
            return 0;
        }
        int content = Utils.estimateTokens(message.content());
        int calls = 0;
        if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
            int callTokens = 0;
            for (ToolCall call : message.toolCalls()) {
                callTokens += Utils.estimateTokens(String.valueOf(call.name()))
                        + Utils.estimateTokens(String.valueOf(call.argumentsJson())) + 4;
            }
            calls = callTokens;
        }
        return content + calls + 8;
    }
}
