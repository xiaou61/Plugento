package io.github.xiaou61.plugento.builtin.harness;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessEvent;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRequest;
import io.github.xiaou61.plugento.kernel.api.harness.HarnessRun;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 执行链路加速（ADR-0097）：同轮只读工具并行，写操作保持串行，结果顺序与事件顺序不变。 */
class DefaultHarnessEngineParallelTest {

    private static final ToolDescriptor READ_A = new ToolDescriptor("read_a", "", "{}", true, false, "test");
    private static final ToolDescriptor READ_B = new ToolDescriptor("read_b", "", "{}", true, false, "test");
    private static final ToolDescriptor WRITE_W = new ToolDescriptor("write_w", "", "{}", false, false, "test");

    @Test
    @DisplayName("同轮两个只读工具并行执行：两个调用同时在途，结果按模型给出的顺序回填")
    void runsReadOnlyToolsInParallel() throws Exception {
        CountDownLatch bothInFlight = new CountDownLatch(2);
        List<ModelRequest> seenRequests = new CopyOnWriteArrayList<>();
        ModelGateway model = (request, onChunk) -> {
            seenRequests.add(request);
            if (seenRequests.size() == 1) {
                onChunk.accept(new ModelChunk("", List.of(
                        new ToolCall("c1", "read_a", "{\"q\":1}"),
                        new ToolCall("c2", "read_b", "{\"q\":2}")), true, 10, 4));
            } else {
                onChunk.accept(new ModelChunk("完成", List.of(), true, 20, 3));
            }
        };
        ToolGateway gateway = new ToolGateway() {
            @Override
            public ToolResult invoke(String runId, String workspaceId, ToolCall call) {
                bothInFlight.countDown();
                try {
                    if (!bothInFlight.await(3, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("只读工具未并行执行：" + call.name());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new ToolResult(call.id(), "res-" + call.name(), false, List.of());
            }

            @Override
            public boolean canRunInParallel(String runId, String workspaceId, ToolCall call) {
                return call.name().startsWith("read_");
            }
        };
        List<HarnessEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch finished = new CountDownLatch(1);
        HarnessRun run = new DefaultHarnessEngine().start(request(model, gateway, List.of(READ_A, READ_B)),
                event -> {
                    events.add(event);
                    if (event instanceof HarnessEvent.RunCompleted) {
                        finished.countDown();
                    }
                });
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(seenRequests).hasSize(2);
        List<ChatMessage> secondStep = seenRequests.get(1).messages();
        List<ChatMessage> toolMessages = secondStep.stream().filter(m -> "tool".equals(m.role())).toList();
        assertThat(toolMessages).extracting(ChatMessage::toolCallId).containsExactly("c1", "c2");
        assertThat(toolMessages).extracting(ChatMessage::content).containsExactly("res-read_a", "res-read_b");
        List<HarnessEvent.ToolRequested> requested = events.stream()
                .filter(HarnessEvent.ToolRequested.class::isInstance)
                .map(HarnessEvent.ToolRequested.class::cast).toList();
        assertThat(requested).extracting(HarnessEvent.ToolRequested::toolCallId).containsExactly("c1", "c2");
        List<HarnessEvent.ToolFinished> toolFinished = events.stream()
                .filter(HarnessEvent.ToolFinished.class::isInstance)
                .map(HarnessEvent.ToolFinished.class::cast).toList();
        assertThat(toolFinished).extracting(HarnessEvent.ToolFinished::toolCallId).containsExactly("c1", "c2");
        assertThat(toolFinished).allMatch(item -> !item.error());
        assertThat(events.get(events.size() - 1)).isInstanceOf(HarnessEvent.RunCompleted.class);
        run.cancel();
    }

    @Test
    @DisplayName("只读与写操作混合：写操作不并行，按原顺序串行执行，最大并发为 1")
    void keepsWriteToolsSerial() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maxActive = new AtomicInteger();
        List<String> callOrder = Collections.synchronizedList(new ArrayList<>());
        ModelGateway model = firstCallThenDone(List.of(
                new ToolCall("c1", "read_a", "{}"),
                new ToolCall("c2", "write_w", "{}"),
                new ToolCall("c3", "read_b", "{}")));
        ToolGateway gateway = new ToolGateway() {
            @Override
            public ToolResult invoke(String runId, String workspaceId, ToolCall call) {
                int now = active.incrementAndGet();
                maxActive.accumulateAndGet(now, Math::max);
                callOrder.add(call.name());
                try {
                    Thread.sleep(15);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    active.decrementAndGet();
                }
                return new ToolResult(call.id(), "ok-" + call.name(), false, List.of());
            }

            @Override
            public boolean canRunInParallel(String runId, String workspaceId, ToolCall call) {
                // 即使只读工具互相并行，写操作也必须截断并行组
                return !"write_w".equals(call.name());
            }
        };
        List<HarnessEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch finished = new CountDownLatch(1);
        new DefaultHarnessEngine().start(request(model, gateway, List.of(READ_A, WRITE_W, READ_B)), event -> {
            events.add(event);
            if (event instanceof HarnessEvent.RunCompleted) {
                finished.countDown();
            }
        });
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(maxActive.get()).isEqualTo(1);
        assertThat(callOrder).containsExactly("read_a", "write_w", "read_b");
        List<String> eventOrder = events.stream()
                .filter(e -> e instanceof HarnessEvent.ToolRequested || e instanceof HarnessEvent.ToolFinished)
                .map(e -> e instanceof HarnessEvent.ToolRequested requested
                        ? "req:" + requested.toolCallId()
                        : "fin:" + ((HarnessEvent.ToolFinished) e).toolCallId())
                .toList();
        assertThat(eventOrder).containsExactly("req:c1", "fin:c1", "req:c2", "fin:c2", "req:c3", "fin:c3");
    }

    @Test
    @DisplayName("并行批次中某个工具抛异常：先发出错误事件并终止 Run，不吞异常")
    void propagatesErrorFromParallelBatch() throws Exception {
        ModelGateway model = firstCallThenDone(List.of(
                new ToolCall("c1", "read_a", "{}"),
                new ToolCall("c2", "read_b", "{}")));
        ToolGateway gateway = new ToolGateway() {
            @Override
            public ToolResult invoke(String runId, String workspaceId, ToolCall call) {
                if ("read_a".equals(call.name())) {
                    throw new IllegalStateException("boom");
                }
                return new ToolResult(call.id(), "ok", false, List.of());
            }

            @Override
            public boolean canRunInParallel(String runId, String workspaceId, ToolCall call) {
                return true;
            }
        };
        List<HarnessEvent> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch failed = new CountDownLatch(1);
        new DefaultHarnessEngine().start(request(model, gateway, List.of(READ_A, READ_B)), event -> {
            events.add(event);
            if (event instanceof HarnessEvent.RunFailed) {
                failed.countDown();
            }
        });
        assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
        HarnessEvent.RunFailed runFailed = events.stream().filter(HarnessEvent.RunFailed.class::isInstance)
                .map(HarnessEvent.RunFailed.class::cast).findFirst().orElseThrow();
        assertThat(runFailed.errorMessage()).contains("boom");
        List<HarnessEvent.ToolFinished> finished = events.stream()
                .filter(HarnessEvent.ToolFinished.class::isInstance)
                .map(HarnessEvent.ToolFinished.class::cast).toList();
        assertThat(finished).anyMatch(item -> "c1".equals(item.toolCallId()) && item.error()
                && "boom".equals(item.output()));
    }

    private static ModelGateway firstCallThenDone(List<ToolCall> calls) {
        AtomicInteger step = new AtomicInteger();
        return (request, onChunk) -> {
            if (step.getAndIncrement() == 0) {
                onChunk.accept(new ModelChunk("", calls, true, 10, 4));
            } else {
                onChunk.accept(new ModelChunk("完成", List.of(), true, 20, 3));
            }
        };
    }

    private static HarnessRequest request(ModelGateway model, ToolGateway gateway, List<ToolDescriptor> tools) {
        return new HarnessRequest("100", "200", "1", "你是助手", null,
                List.of(new ChatMessage("user", "并行查一下")), tools, model, gateway);
    }
}
