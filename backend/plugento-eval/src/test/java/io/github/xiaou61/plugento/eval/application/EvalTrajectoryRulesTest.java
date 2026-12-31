package io.github.xiaou61.plugento.eval.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.eval.application.EvalTrajectoryRules.Event;
import io.github.xiaou61.plugento.eval.application.EvalTrajectoryRules.Trajectory;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalTrajectoryRulesTest {

    private static Event call(String callId, String tool, String args) {
        String escapedArgs = args.replace("\\", "\\\\").replace("\"", "\\\"");
        return new Event("TOOL_CALL", "{\"toolCallId\":\"" + callId + "\",\"toolName\":\"" + tool
                + "\",\"argumentsJson\":\"" + escapedArgs + "\"}");
    }

    private static Event result(String callId, boolean error) {
        return new Event("TOOL_RESULT", "{\"toolCallId\":\"" + callId + "\",\"error\":" + error + "}");
    }

    @Test
    @DisplayName("轨迹指标：步骤数 / 冗余调用 / 无效工具错误率 / 首次成功步数 / 工具选择准确率")
    void computesTrajectoryMetrics() {
        List<Event> events = List.of(
                call("c1", "query_order", "{\"id\":1}"),
                result("c1", true),
                call("c2", "query_order", "{\"id\":1}"),
                result("c2", true),
                call("c3", "refund", "{\"id\":2}"),
                result("c3", false),
                call("c4", "notify", "{\"id\":2}"),
                result("c4", false));
        Trajectory trajectory = EvalTrajectoryRules.evaluate(events, List.of("query_order", "refund"));
        assertThat(trajectory.steps()).isEqualTo(4);
        assertThat(trajectory.redundantCalls()).isEqualTo(1);
        assertThat(trajectory.invalidToolErrors()).isEqualTo(2);
        assertThat(trajectory.invalidToolRate()).isEqualTo(0.5);
        assertThat(trajectory.firstSuccessStep()).isEqualTo(3);
        assertThat(trajectory.actualTools()).containsExactly("query_order", "refund", "notify");
        assertThat(trajectory.matched()).containsExactly("query_order", "refund");
        assertThat(trajectory.unexpected()).containsExactly("notify");
        assertThat(trajectory.toolSelectionAccuracy()).isEqualTo(0.6667);
        assertThat(trajectory.trajectoryPassed()).isFalse();
        assertThat(trajectory.sequence()).containsExactly("query_order", "query_order", "refund", "notify");
    }

    @Test
    @DisplayName("期望工具集合为空时不计算工具选择准确率且轨迹默认通过")
    void emptyExpectedTools() {
        Trajectory trajectory = EvalTrajectoryRules.evaluate(
                List.of(call("c1", "search", "{}"), result("c1", false)), List.of());
        assertThat(trajectory.toolSelectionAccuracy()).isNull();
        assertThat(trajectory.trajectoryPassed()).isTrue();
        assertThat(trajectory.firstSuccessStep()).isEqualTo(1);
    }

    @Test
    @DisplayName("无工具调用与缺失 TOOL_RESULT 的容错")
    void noCallsAndMissingResult() {
        Trajectory none = EvalTrajectoryRules.evaluate(List.of(), List.of("query"));
        assertThat(none.steps()).isZero();
        assertThat(none.invalidToolRate()).isEqualTo(0.0);
        assertThat(none.firstSuccessStep()).isNull();
        assertThat(none.trajectoryPassed()).isFalse();

        Trajectory missingResult = EvalTrajectoryRules.evaluate(List.of(call("x", "query", "{}")), List.of("query"));
        assertThat(missingResult.invalidToolErrors()).isEqualTo(1);
        assertThat(missingResult.firstSuccessStep()).isNull();
        assertThat(missingResult.trajectoryPassed()).isTrue();
    }

    @Test
    @DisplayName("轨迹 JSON 序列化与反序列化往返一致")
    void jsonRoundTrip() {
        Trajectory original = EvalTrajectoryRules.evaluate(
                List.of(call("c1", "a", "{}"), result("c1", false)), List.of("a"));
        Trajectory restored = EvalTrajectoryRules.fromJson(EvalTrajectoryRules.toJson(original));
        assertThat(restored).isNotNull();
        assertThat(restored.steps()).isEqualTo(original.steps());
        assertThat(restored.firstSuccessStep()).isEqualTo(original.firstSuccessStep());
        assertThat(restored.toolSelectionAccuracy()).isEqualTo(original.toolSelectionAccuracy());
        assertThat(restored.trajectoryPassed()).isTrue();
        assertThat(restored.actualTools()).containsExactly("a");
    }
}
