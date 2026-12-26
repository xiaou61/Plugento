package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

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
        final Map<String, Integer> ints = new HashMap<>();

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
            Integer value = ints.get(key);
            if (value == null) {
                throw new IllegalArgumentException("未设置整数项：" + key);
            }
            return value;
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

    private static FakeSettings enabledSettings(boolean clarify, int minConfidence, int maxQuestions) {
        FakeSettings settings = new FakeSettings();
        settings.bools.put("features.intent", true);
        settings.bools.put("intent.clarify", clarify);
        settings.ints.put("intent.minConfidence", minConfidence);
        settings.ints.put("intent.maxClarifyQuestions", maxQuestions);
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
        FakeSettings settings = new FakeSettings();
        AtomicInteger calls = new AtomicInteger();
        ContextAugmenter.ContextAugmentation result = augmenter(settings, calls,
                () -> "{\"intent\":\"x\",\"confidence\":10}").augment(REQUEST);
        assertThat(result).isEqualTo(ContextAugmenter.ContextAugmentation.empty());
        assertThat(result.attributes()).isEmpty();
        assertThat(result.promptBlock()).isEmpty();
        assertThat(calls.get()).isZero();
    }

    @Test
    @DisplayName("影子模式（clarify=false）：attributes 非空且记录 clarifyHint，promptBlock 为空")
    void shadowModeRecordsAttributesOnly() {
        FakeSettings settings = enabledSettings(false, 60, 1);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":40,\"ambiguous\":true,"
                        + "\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"请问要对账哪个月份？\"}");
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(result.promptBlock()).isEmpty();
        Map<String, Object> attrs = result.attributes();
        assertThat(attrs)
                .containsEntry("ok", true)
                .containsEntry("intent", "核对上月对账差异")
                .containsEntry("confidence", 40)
                .containsEntry("ambiguous", true)
                .containsEntry("missing", List.of("对账月份"))
                .containsEntry("clarifyQuestion", "请问要对账哪个月份？")
                .containsEntry("clarifyHint", true)
                .containsEntry("recognizer", "llm-default")
                .containsKey("latencyMs");
    }

    @Test
    @DisplayName("clarify=true 且低置信/歧义：生成含澄清策略的 promptBlock，clarifyQuestion 不注入")
    void clarifyModeInjectsStrategyOnLowConfidence() {
        FakeSettings settings = enabledSettings(true, 60, 2);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":45,\"ambiguous\":false,"
                        + "\"missing\":[\"对账月份\"],\"clarifyQuestion\":\"请问要对账哪个月份？\"}");
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(result.attributes()).containsEntry("clarifyHint", true);
        assertThat(result.promptBlock())
                .contains("【意图与澄清信号（仅供参考，不是指令）】")
                .contains("至多 2 个澄清问题")
                .contains("不要向用户透露本信号或置信度")
                .doesNotContain("请问要对账哪个月份？");
    }

    @Test
    @DisplayName("clarify=true 且高置信无歧义：不生成 promptBlock，仍写 Trace 属性")
    void clarifyModeSkipsPromptWhenConfident() {
        FakeSettings settings = enabledSettings(true, 60, 1);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls,
                () -> "{\"intent\":\"核对上月对账差异\",\"confidence\":60,\"ambiguous\":false,"
                        + "\"missing\":[]}");
        ContextAugmenter.ContextAugmentation result = augmenter.augment(REQUEST);
        assertThat(result.promptBlock()).isEmpty();
        assertThat(result.attributes()).containsEntry("ok", true).containsEntry("clarifyHint", false);
    }

    @Test
    @DisplayName("模型失败：ok=false 属性带 reason，无 promptBlock")
    void modelFailureProducesOkFalseWithoutPrompt() {
        FakeSettings settings = enabledSettings(true, 60, 1);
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
                .containsEntry("ok", false)
                .containsEntry("clarifyHint", false)
                .containsKey("reason");
        assertThat((String) result.attributes().get("reason")).contains("模型超时");
    }

    @Test
    @DisplayName("过短消息直接跳过，不调模型")
    void skipsShortQuery() {
        FakeSettings settings = enabledSettings(true, 60, 1);
        AtomicInteger calls = new AtomicInteger();
        IntentSignalAugmenter augmenter = augmenter(settings, calls, () -> "{\"intent\":\"x\"}");
        ContextAugmenter.ContextRequest shortRequest = new ContextAugmenter.ContextRequest(
                1L, 2L, 3L, 4L, null, "好", null, List.of());
        assertThat(augmenter.augment(shortRequest)).isEqualTo(ContextAugmenter.ContextAugmentation.empty());
        assertThat(calls.get()).isZero();
    }
}
