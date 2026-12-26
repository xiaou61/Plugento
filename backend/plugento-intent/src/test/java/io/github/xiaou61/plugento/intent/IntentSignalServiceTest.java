package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IntentSignalServiceTest {

    @Test
    @DisplayName("识别成功：只传最新用户消息（截断 ≤1000 字符）、runId=null 默认 Profile、返回解析结果")
    void recognizesWithBoundedInput() {
        AtomicReference<ModelRequest> captured = new AtomicReference<>();
        ModelGateway gateway = (request, onChunk) -> {
            captured.set(request);
            onChunk.accept(new ModelChunk(
                    "{\"intent\":\"核对上月对账差异\",\"confidence\":78,\"ambiguous\":false,\"missing\":[]}",
                    List.of(), true, null, null));
        };
        IntentSignalService service = new IntentSignalService(gateway);
        try {
            String longQuery = "核".repeat(1500);
            IntentSignal signal = service.recognize(7L, "  " + longQuery + "  ");
            assertThat(signal.ok()).isTrue();
            assertThat(signal.intent()).isEqualTo("核对上月对账差异");
            assertThat(signal.confidence()).isEqualTo(78);
            assertThat(signal.recognizer()).isEqualTo("llm-default");
            assertThat(signal.latencyMs()).isGreaterThanOrEqualTo(0);

            ModelRequest request = captured.get();
            assertThat(request.modelProfileId()).isNull();
            assertThat(request.workspaceId()).isEqualTo("7");
            assertThat(request.runId()).isNull();
            assertThat(request.tools()).isEmpty();
            assertThat(request.messages()).hasSize(2);
            assertThat(request.messages().get(0).role()).isEqualTo("system");
            assertThat(request.messages().get(0).content()).contains("意图与歧义识别器");
            assertThat(request.messages().get(1).role()).isEqualTo("user");
            assertThat(request.messages().get(1).content()).hasSize(IntentSignalPrompt.MAX_QUERY_CHARS);
        } finally {
            service.destroy();
        }
    }

    @Test
    @DisplayName("模型异常回退 ok=false，不抛出阻塞 Run")
    void fallsBackOnModelError() {
        ModelGateway gateway = (request, onChunk) -> {
            throw new IllegalStateException("模型服务不可用");
        };
        IntentSignalService service = new IntentSignalService(gateway);
        try {
            IntentSignal signal = service.recognize(1L, "帮我核对上月对账差异");
            assertThat(signal.ok()).isFalse();
            assertThat(signal.error()).contains("模型服务不可用");
            assertThat(signal.intent()).isEmpty();
        } finally {
            service.destroy();
        }
    }

    @Test
    @DisplayName("模型超时有界：超时后回退 ok=false reason=timeout")
    void timesOutWithinBound() {
        ModelGateway gateway = (request, onChunk) -> {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            onChunk.accept(new ModelChunk("{\"intent\":\"迟到\",\"confidence\":90}", List.of(), true, null, null));
        };
        IntentSignalService service = new IntentSignalService(gateway, Duration.ofMillis(100));
        try {
            long started = System.currentTimeMillis();
            IntentSignal signal = service.recognize(1L, "帮我核对上月对账差异");
            long elapsed = System.currentTimeMillis() - started;
            assertThat(signal.ok()).isFalse();
            assertThat(signal.error()).isEqualTo("timeout");
            assertThat(elapsed).isLessThan(1500);
        } finally {
            service.destroy();
        }
    }

    @Test
    @DisplayName("空或过短输入直接跳过，不调用模型")
    void skipsEmptyQueryWithoutModelCall() {
        AtomicReference<ModelRequest> captured = new AtomicReference<>();
        ModelGateway gateway = (request, onChunk) -> captured.set(request);
        IntentSignalService service = new IntentSignalService(gateway);
        try {
            IntentSignal blank = service.recognize(1L, "  ");
            assertThat(blank.ok()).isFalse();
            assertThat(blank.error()).isEqualTo("empty-query");
            assertThat(service.recognize(1L, "好").ok()).isFalse();
            assertThat(captured.get()).isNull();
        } finally {
            service.destroy();
        }
    }
}
