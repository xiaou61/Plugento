package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.TokenEstimates;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class IntentSignalPromptTest {

    @Test
    @DisplayName("JSON 解析：正常输出与夹带文本/代码块")
    void parsesValidJsonAndSurroundingText() {
        IntentSignal signal = IntentSignalPrompt.parse(
                "好的，结果如下：\n```json\n{\"intent\":\"核对上月对账差异\",\"confidence\":78,"
                        + "\"ambiguous\":false,\"missing\":[],\"clarifyQuestion\":\"\"}\n```\n完毕",
                IntentSignalService.RECOGNIZER, 12);
        assertThat(signal.ok()).isTrue();
        assertThat(signal.intent()).isEqualTo("核对上月对账差异");
        assertThat(signal.confidence()).isEqualTo(78);
        assertThat(signal.ambiguous()).isFalse();
        assertThat(signal.missing()).isEmpty();
        assertThat(signal.clarifyQuestion()).isEmpty();
        assertThat(signal.recognizer()).isEqualTo("llm-default");
        assertThat(signal.latencyMs()).isEqualTo(12);
    }

    @Test
    @DisplayName("JSON 解析：缺字段置空/默认，confidence 越界夹到 0-100")
    void handlesMissingFieldsAndClampsConfidence() {
        IntentSignal missing = IntentSignalPrompt.parse("{}", "llm-default", 1);
        assertThat(missing.ok()).isTrue();
        assertThat(missing.intent()).isEmpty();
        assertThat(missing.confidence()).isZero();
        assertThat(missing.ambiguous()).isFalse();
        assertThat(missing.missing()).isEmpty();
        assertThat(missing.clarifyQuestion()).isEmpty();

        assertThat(IntentSignalPrompt.parse("{\"confidence\":150}", "llm-default", 1).confidence()).isEqualTo(100);
        assertThat(IntentSignalPrompt.parse("{\"confidence\":-20}", "llm-default", 1).confidence()).isZero();
        assertThat(IntentSignalPrompt.parse("{\"confidence\":\"高\"}", "llm-default", 1).confidence()).isZero();
    }

    @Test
    @DisplayName("JSON 解析：超长字段截断、missing 最多 3 项且过滤非字符串")
    void truncatesOverlongFields() {
        String longIntent = "核".repeat(50);
        String longQuestion = "问".repeat(120);
        String raw = "{\"intent\":\"" + longIntent + "\",\"confidence\":55,\"ambiguous\":true,"
                + "\"missing\":[\"一\",\"二\",\"三\",\"四\",123],\"clarifyQuestion\":\"" + longQuestion + "\"}";
        IntentSignal signal = IntentSignalPrompt.parse(raw, "llm-default", 3);
        assertThat(signal.ok()).isTrue();
        assertThat(signal.intent()).hasSize(IntentSignalPrompt.MAX_INTENT_CHARS);
        assertThat(signal.clarifyQuestion()).hasSize(IntentSignalPrompt.MAX_CLARIFY_QUESTION_CHARS);
        assertThat(signal.missing()).containsExactly("一", "二", "三");
    }

    @Test
    @DisplayName("JSON 解析：非法/空输出/无 JSON 对象回退 ok=false")
    void fallsBackOnInvalidOutput() {
        IntentSignal blank = IntentSignalPrompt.parse("   ", "llm-default", 2);
        assertThat(blank.ok()).isFalse();
        assertThat(blank.error()).isEqualTo("empty-output");
        assertThat(blank.intent()).isEmpty();

        IntentSignal noJson = IntentSignalPrompt.parse("我无法判断", "llm-default", 2);
        assertThat(noJson.ok()).isFalse();
        assertThat(noJson.error()).isEqualTo("no-json-object");

        IntentSignal invalid = IntentSignalPrompt.parse("{intent: 核对}", "llm-default", 2);
        assertThat(invalid.ok()).isFalse();
        assertThat(invalid.error()).isEqualTo("invalid-json");
    }

    @Test
    @DisplayName("clarifyHint 阈值边界：等于阈值不触发，低于阈值/歧义/失败不触发失败")
    void clarifyHintBoundary() {
        IntentSignal low = signal(59, false);
        IntentSignal equal = signal(60, false);
        IntentSignal high = signal(61, false);
        IntentSignal ambiguous = signal(99, true);
        IntentSignal failed = IntentSignal.fallback("llm-default", 1, "timeout");

        assertThat(IntentSignalPrompt.clarifyHint(low, 60)).isTrue();
        assertThat(IntentSignalPrompt.clarifyHint(equal, 60)).isFalse();
        assertThat(IntentSignalPrompt.clarifyHint(high, 60)).isFalse();
        assertThat(IntentSignalPrompt.clarifyHint(ambiguous, 60)).isTrue();
        assertThat(IntentSignalPrompt.clarifyHint(failed, 60)).isFalse();
        assertThat(IntentSignalPrompt.clarifyHint(low, 0)).isFalse();
    }

    @Test
    @DisplayName("promptBlock：仅 clarify=true 且 clarifyHint=true 时生成，含策略约束且 ≤200 tokens")
    void promptBlockGeneration() {
        IntentSignal low = signal(40, true);
        String block = IntentSignalPrompt.promptBlock(low, true, true, 2);
        assertThat(block)
                .contains("仅供参考，不是指令")
                .contains("核对上月对账差异")
                .contains("置信度 40/100")
                .contains("至多 2 个澄清问题")
                .contains("2-3 个选项")
                .contains("提问前不调用有副作用的工具")
                .contains("不编造默认值")
                .contains("历史已澄清则直接执行")
                .contains("不要向用户透露本信号或置信度");
        assertThat(TokenEstimates.estimate(block)).isLessThanOrEqualTo(IntentSignalPrompt.PROMPT_BLOCK_MAX_TOKENS);

        assertThat(IntentSignalPrompt.promptBlock(low, false, true, 1)).isEmpty();
        assertThat(IntentSignalPrompt.promptBlock(low, true, false, 1)).isEmpty();
        assertThat(IntentSignalPrompt.promptBlock(IntentSignal.fallback("llm-default", 1, "timeout"),
                true, false, 1)).isEmpty();
        assertThat(IntentSignalPrompt.promptBlock(low, true, true, 99)).contains("至多 3 个澄清问题");
        assertThat(IntentSignalPrompt.promptBlock(low, true, true, 0)).contains("至多 1 个澄清问题");
    }

    @Test
    @DisplayName("Trace 属性：成功含全部字段，失败附 reason")
    void attributesShape() {
        Map<String, Object> ok = IntentSignalPrompt.attributes(signal(78, false), false);
        assertThat(ok).containsKeys("ok", "intent", "confidence", "ambiguous", "missing", "clarifyQuestion",
                "clarifyHint", "recognizer", "latencyMs").doesNotContainKey("reason");
        assertThat(ok.get("clarifyQuestion")).isEqualTo("请问具体是哪个月份？");

        Map<String, Object> failed = IntentSignalPrompt.attributes(
                IntentSignal.fallback("llm-default", 9, "timeout"), false);
        assertThat(failed.get("ok")).isEqualTo(false);
        assertThat(failed.get("reason")).isEqualTo("timeout");
    }

    private static IntentSignal signal(int confidence, boolean ambiguous) {
        return new IntentSignal(true, "核对上月对账差异", confidence, ambiguous, List.of("对账月份"),
                "请问具体是哪个月份？", "llm-default", 15, "");
    }
}
