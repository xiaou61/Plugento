package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.TokenEstimates;
import io.github.xiaou61.plugento.kernel.api.context.ContextAugmenter;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelGateway;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IntentSignalAugmenterTest {

    private static final ContextAugmenter.ContextRequest REQUEST = new ContextAugmenter.ContextRequest(
            1L, 2L, 3L, 4L, null, "帮我核对一下对账", null, List.of());

    private static final class FakeSettings implements PlatformSettingsApi {
        final Map<String, Boolean> bools = new HashMap<>();

        @Override
        public boolean isFeatureEnabled(long workspaceId, String moduleId) {
            return bools.getOrDefault("features." + moduleId, false);
        }

        @Override
        public boolean getBoolean(long workspaceId, String key) {
            Boolean value = bools.get(key);
            if (value == null) {
                throw new IllegalArgumentException("未设置布尔项：" + key);
            }
            return value;
        }

        @Override
        public int getInt(long workspaceId, String key) {
            throw new UnsupportedOperationException("意图增强器不应读取整数项：" + key);
        }

        @Override
        public SettingsView getSettings(long workspaceId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SettingsView updateSettings(long workspaceId, Map<String, Object> values) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SettingsView resetSettings(long workspaceId, List<String> keys) {
            throw new UnsupportedOperationException();
        }
    }

    private static FakeSettings settings(boolean feature, boolean clarify, boolean shadow) {
        FakeSettings settings = new FakeSettings();
        settings.bools.put("features.intent", feature);
        settings.bools.put("intent.clarify", clarify);
        settings.bools.put("intent.shadow", shadow);
        return settings;
    }

    private static IntentSignalAugmenter augmenter(FakeSettings settings, AtomicInteger calls,
            Supplier<String> output) {
        ModelGateway gateway = (request, onChunk) -> {
            calls.incrementAndGet();
            onChunk.accept(new ModelChunk(output.get(), List.of(), true, null, null));
        };
        return new IntentSignalAugmenter(settings, new IntentSignalService(gateway));
    }

    @Test
    @DisplayName("features.intent=false：返回 empty，不调模型不写属性")
    void disabledReturnsEmptyWithoutModelCall() {
        FakeSettings settings = settings(false, true, true);
        AtomicInteger calls = new AtomicInteger();
        ContextAugmenter.ContextAugmentation result = augmenter(settings, calls,
                () -> "{\"intent\":\"x\",\"confidence\":10}").augment(REQUEST);
        assertThat(result).isEqualTo(ContextAugmenter.ContextAugmentation.empty());
        assertThat(result.attributes()).isEmpty();
        assertThat(result.promptBlock()).isEmpty();
        assertThat(calls.get()).isZero();
    }

    @Test
    @DisplayName("clarify=true 且 shadow=false：仅注入静态澄清指引，attributes 为空（不写 Trace）、不调模型")
    void clarifyOnlyInjectsGuidanceWithoutModelCall() {
        FakeSettings settings = settings(true, true, false);
        AtomicInteger calls = new AtomicInteger();
        ContextAugmenter.ContextAugmentation result = augmenter(settings, calls,
                () -> "{\"intent\":\"x\",\"confidence\":10}").augment(REQUEST);
        assertThat(calls.get()).isZero();
        assertThat(result.promptBlock()).isEqualTo(IntentSignalPrompt.CLARIFY_GUIDANCE);
        assertThat(TokenEstimates.estimate(result.promptBlock())).isLessThanOrEqualTo(100);
        assertThat(result.attributes()).isEmpty();
        assertThat(result.citations()).isEmpty();
    }

    @Test
    @DisplayName("clarify=false 且 shadow=false：返回 empty，不调模型")
    void clarifyAndShadowOffReturnsEmpty() {
        FakeSettings settings = settings(true, false, false);
        AtomicInteger calls = new AtomicInteger();
        ContextAugmenter.ContextAugmentation result = augmenter(settings, calls,
                () -> "{\"intent\":\"x\",\"confidence\":10}").augment(REQUEST);
        assertThat(result).isEqualTo(ContextAugmenter.ContextAugmentation.empty());
        assertThat(calls.get()).isZero();
    }

    @Test
    @DisplayName("shadow=true 且 clarify=false：调模型一次，attributes 含 shadow=true 与信号字段，promptBlock 为空")
    void shadowOnlyRecordsAttributesWithoutPrompt() {
        FakeSettings settings = settings(true, false, true);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":40,\"ambiguous\":true,"
                        + "\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"请问要对账哪个月份？\"}");
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(result.promptBlock()).isEmpty();
        Map<String, Object> attrs = result.attributes();
        assertThat(attrs)
                .containsEntry("shadow", true)
                .containsEntry("ok", true)
                .containsEntry("intent", "核对上月对账差异")
                .containsEntry("confidence", 40)
                .containsEntry("ambiguous", true)
                .containsEntry("missing", List.of("对账月份"))
                .containsEntry("clarifyQuestion", "请问要对账哪个月份？")
                .containsEntry("clarifyHint", true)
                .containsEntry("recognizer", "llm-default")
                .containsKey("latencyMs")
                .doesNotContainKey("reason");
    }

    @Test
    @DisplayName("clarify=true 且 shadow=true：同时注入指引与写 Trace 属性，clarifyHint 按固定阈值 60")
    void clarifyAndShadowBothApply() {
        FakeSettings settings = settings(true, true, true);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":60,\"ambiguous\":false,\"missing\":[]}");
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(result.promptBlock()).isEqualTo(IntentSignalPrompt.CLARIFY_GUIDANCE);
        assertThat(result.attributes())
                .containsEntry("shadow", true)
                .containsEntry("ok", true)
                .containsEntry("clarifyHint", false);

        AtomicInteger calls2 = new AtomicInteger();
        IntentSignalAugmenter low = augmenter(settings, calls2,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":59,\"ambiguous\":false,\"missing\":[]}");
        assertThat(low.augment(REQUEST).attributes()).containsEntry("clarifyHint", true);
    }

    @Test
    @DisplayName("shadow=true 模型失败：ok=false 属性带 reason，不阻塞；promptBlock 仍为空")
    void modelFailureProducesOkFalseWithoutPrompt() {
        FakeSettings settings = settings(true, false, true);
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = (request, onChunk) -> {
            calls.incrementAndGet();
            throw new IllegalStateException("模型超时");
        };
        IntentSignalAugmenter augmenter = new IntentSignalAugmenter(settings, new IntentSignalService(gateway));
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(result.promptBlock()).isEmpty();
        assertThat(result.attributes())
                .containsEntry("shadow", true)
                .containsEntry("ok", false)
                .containsEntry("clarifyHint", false)
                .containsKey("reason");
        assertThat((String) result.attributes().get("reason")).contains("模型超时");
    }

    @Test
    @DisplayName("shadow=true 过短消息不调模型；clarify=true 时仍返回指引")
    void skipsShortQueryForShadowButKeepsGuidance() {
        FakeSettings settings = settings(true, true, true);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls, () -> "{\"intent\":\"x\"}");
        ContextAugmenter.ContextRequest shortRequest = new ContextAugmenter.ContextRequest(
                1L, 2L, 3L, 4L, null, "好", null, List.of());
        ContextAugmenter.ContextAugmentation result = augmenter.augment(shortRequest);
        assertThat(calls.get()).isZero();
        assertThat(result.promptBlock()).isEqualTo(IntentSignalPrompt.CLARIFY_GUIDANCE);
        assertThat(result.attributes()).isEmpty();
    }
}
