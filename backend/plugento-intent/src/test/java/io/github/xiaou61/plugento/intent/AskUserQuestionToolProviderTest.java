package io.github.xiaou61.plugento.intent;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AskUserQuestionToolProviderTest {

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
        public Map<String, Object> effectiveValues(long workspaceId) {
            Map<String, Object> out = new HashMap<>(ints);
            out.putAll(bools);
            return out;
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

    private static FakeSettings settings(boolean feature, boolean clarify, int maxQuestions) {
        FakeSettings settings = new FakeSettings();
        settings.bools.put("features.intent", feature);
        settings.bools.put("intent.clarify", clarify);
        settings.ints.put("intent.maxClarifyQuestions", maxQuestions);
        return settings;
    }

    private static AskUserQuestionToolProvider provider(boolean feature, boolean clarify, int maxQuestions) {
        return new AskUserQuestionToolProvider(settings(feature, clarify, maxQuestions));
    }

    private static ToolInvocationContext ctx(long runId) {
        return new ToolInvocationContext(11L, 22L, runId, "call-1");
    }

    private static String questions(String... questions) {
        StringBuilder out = new StringBuilder("{\"questions\":[");
        for (int i = 0; i < questions.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(questions[i]);
        }
        return out.append("]}").toString();
    }

    private static String q(String question) {
        return "{\"question\":\"" + question + "\"}";
    }

    @Test
    @DisplayName("元数据与可用性：intent/clarify 开关控制，只读内置工具不占插件授权")
    void metadataAndAvailability() {
        AskUserQuestionToolProvider enabled = provider(true, true, 1);
        assertThat(enabled.extensionId()).isEqualTo("intent");
        assertThat(enabled.trustLevel()).isEqualTo(TrustLevel.BUILTIN);
        assertThat(enabled.requiresPluginGrant()).isFalse();
        assertThat(enabled.available(1L)).isTrue();
        assertThat(provider(false, true, 1).available(1L)).isFalse();
        assertThat(provider(true, false, 1).available(1L)).isFalse();

        List<ToolDescriptor> tools = enabled.listTools();
        assertThat(tools).hasSize(1);
        ToolDescriptor descriptor = tools.get(0);
        assertThat(descriptor.name()).isEqualTo("ask_user_question");
        assertThat(descriptor.readOnly()).isTrue();
        assertThat(descriptor.destructive()).isFalse();
        assertThat(descriptor.origin()).isEqualTo("intent");
        assertThat(descriptor.inputSchemaJson())
                .contains("\"questions\"")
                .contains("\"minItems\":1")
                .contains("\"maxItems\":3")
                .contains("\"minItems\":2")
                .contains("\"maxItems\":4")
                .contains("\"required\":[\"questions\"]")
                .contains("\"required\":[\"question\"]")
                .contains("\"required\":[\"label\"]");
    }

    @Test
    @DisplayName("缺少上下文、未开启或工具名不匹配时拒绝")
    void rejectsMissingContextDisabledOrUnknownTool() {
        AskUserQuestionToolProvider enabled = provider(true, true, 1);
        assertThat(enabled.invoke("ask_user_question", questions(q("问什么"))).error()).isTrue();
        ToolResult disabled = provider(true, false, 1).invoke("ask_user_question", questions(q("问什么")), ctx(33L));
        assertThat(disabled.error()).isTrue();
        assertThat(disabled.content()).contains("未开启");
        ToolResult unknown = enabled.invoke("other_tool", questions(q("问什么")), ctx(33L));
        assertThat(unknown.error()).isTrue();
        assertThat(unknown.content()).contains("未知工具");
    }

    @Test
    @DisplayName("合法调用：自由文本与带选项/标题/多选均成功，返回非 error 提示文案")
    void acceptsValidQuestions() {
        AskUserQuestionToolProvider provider = provider(true, true, 3);
        ToolResult freeText = provider.invoke("ask_user_question", questions(q("请问要对账哪个月份？")), ctx(1L));
        assertThat(freeText.error()).isFalse();
        assertThat(freeText.content()).contains("问题已呈现给用户").contains("请结束本轮等待回答");
        assertThat(freeText.artifacts()).isEmpty();
        assertThat(freeText.toolCallId()).isEqualTo("call-1");

        String withOptions = questions(
                "{\"header\":\"对账月份\",\"question\":\"请问要对账哪个月份？\",\"multiSelect\":false,"
                        + "\"options\":[{\"label\":\"上月\",\"description\":\"上一个自然月\"},{\"label\":\"本月\"}]}");
        ToolResult options = provider.invoke("ask_user_question", withOptions, ctx(2L));
        assertThat(options.error()).isFalse();
        assertThat(options.content()).contains("问题已呈现给用户");
    }

    @Test
    @DisplayName("参数校验：questions 非空、条数受 maxClarifyQuestions 限制、question/header/options 约束")
    void rejectsInvalidArguments() {
        AskUserQuestionToolProvider provider = provider(true, true, 1);
        assertError(provider.invoke("ask_user_question", "{}", ctx(1L)), "questions 不能为空");
        assertError(provider.invoke("ask_user_question", "{\"questions\":[]}", ctx(1L)), "questions 不能为空");
        assertError(provider.invoke("ask_user_question", "{\"questions\":\"x\"}", ctx(1L)), "questions 不能为空");
        assertError(provider.invoke("ask_user_question", "not-json", ctx(1L)), "不是合法 JSON");
        assertError(provider.invoke("ask_user_question", questions(q("一"), q("二")), ctx(1L)), "最多 1 条");
        assertError(provider.invoke("ask_user_question", questions("{\"question\":\"  \"}"), ctx(1L)),
                "question 不能为空");
        assertError(provider.invoke("ask_user_question", questions(q("问".repeat(301))), ctx(1L)), "过长");
        assertError(provider.invoke("ask_user_question",
                questions("{\"header\":\"" + "标".repeat(13) + "\",\"question\":\"问\"}"), ctx(1L)), "header 过长");
        assertError(provider.invoke("ask_user_question",
                questions("{\"question\":\"问\",\"options\":[{\"label\":\"唯一\"}]}"), ctx(1L)), "2-4 项");
        assertError(provider.invoke("ask_user_question",
                questions("{\"question\":\"问\",\"options\":[{\"label\":\"1\"},{\"label\":\"2\"},{\"label\":\"3\"},"
                        + "{\"label\":\"4\"},{\"label\":\"5\"}]}"), ctx(1L)), "2-4 项");
        assertError(provider.invoke("ask_user_question",
                questions("{\"question\":\"问\",\"options\":[{\"label\":\"1\"},{\"label\":\"\"}]}"), ctx(1L)),
                "label 不能为空");
        assertError(provider.invoke("ask_user_question", questions("\"not-object\""), ctx(1L)), "格式不正确");

        AskUserQuestionToolProvider three = provider(true, true, 3);
        assertThat(three.invoke("ask_user_question", questions(q("一"), q("二"), q("三")), ctx(9L)).error()).isFalse();
        assertError(three.invoke("ask_user_question", questions(q("一"), q("二"), q("三"), q("四")), ctx(10L)),
                "最多 3 条");
        // 运行时上限受设置影响：max=2 时 3 条被拒
        AskUserQuestionToolProvider two = provider(true, true, 2);
        assertError(two.invoke("ask_user_question", questions(q("一"), q("二"), q("三")), ctx(11L)), "最多 2 条");
        assertThat(two.invoke("ask_user_question", questions(q("一"), q("二")), ctx(12L)).error()).isFalse();
    }

    @Test
    @DisplayName("同一 Run 只允许成功调用一次：二次调用返回 error 文本；不同 Run 互不影响；校验失败不占用名额")
    void oneSuccessfulAskPerRun() {
        AskUserQuestionToolProvider provider = provider(true, true, 1);
        ToolResult invalid = provider.invoke("ask_user_question", questions(q("一"), q("二")), ctx(33L));
        assertThat(invalid.error()).isTrue();
        ToolResult first = provider.invoke("ask_user_question", questions(q("请问要对账哪个月份？")), ctx(33L));
        assertThat(first.error()).isFalse();

        ToolResult second = provider.invoke("ask_user_question", questions(q("再问一次")), ctx(33L));
        assertThat(second.error()).isTrue();
        assertThat(second.content()).contains("本轮已经向用户提过问题").contains("请结束本轮等待回答");

        ToolResult otherRun = provider.invoke("ask_user_question", questions(q("另一个 Run")), ctx(34L));
        assertThat(otherRun.error()).isFalse();
    }

    @Test
    @DisplayName("已提问 Run 记录有界（LRU 512）：最旧记录被淘汰后可再次提问")
    void askedRunTrackingIsBounded() {
        AskUserQuestionToolProvider provider = provider(true, true, 1);
        for (long runId = 1; runId <= 512; runId++) {
            assertThat(provider.invoke("ask_user_question", questions(q("问")), ctx(runId)).error()).isFalse();
        }
        assertThat(provider.invoke("ask_user_question", questions(q("问")), ctx(1L)).error()).isTrue();
        assertThat(provider.invoke("ask_user_question", questions(q("问")), ctx(513L)).error()).isFalse();
        // 加入第 513 个 Run 后最旧的 Run 1 被淘汰
        assertThat(provider.invoke("ask_user_question", questions(q("问")), ctx(1L)).error()).isFalse();
    }

    private static void assertError(ToolResult result, String expected) {
        assertThat(result.error()).as(result.content()).isTrue();
        assertThat(result.content()).contains(expected);
    }
}
