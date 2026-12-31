package io.github.xiaou61.plugento.observability.anomaly;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRules.Event;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRules.Finding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RunAnomalyRulesTest {

    private static Event user(String content) {
        return new Event("USER_MESSAGE", "{\"content\":\"" + content + "\"}");
    }

    private static Event call(String callId, String tool, String args) {
        return new Event("TOOL_CALL", "{\"toolCallId\":\"" + callId + "\",\"toolName\":\"" + tool
                + "\",\"argumentsJson\":" + args + "}");
    }

    private static Event result(String callId, boolean error, String output) {
        return new Event("TOOL_RESULT", "{\"toolCallId\":\"" + callId + "\",\"error\":" + error
                + ",\"output\":\"" + output + "\"}");
    }

    private static Event answer(String content) {
        return new Event("ASSISTANT_MESSAGE", "{\"content\":\"" + content + "\"}");
    }

    private static List<Integer> baseline(int count, int value) {
        List<Integer> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(value);
        }
        return list;
    }

    @Test
    @DisplayName("FALSE_SUCCESS HIGH：工具执行失败后最终答复仍声称已保存")
    void falseSuccessHigh() {
        List<Finding> findings = RunAnomalyRules.evaluate("把结果保存到文件",
                null,
                List.of(user("把结果保存到文件"), call("c1", "write_report", "{}"),
                        result("c1", true, "权限不足"), answer("报告已保存到文件")),
                List.of());
        assertThat(findings).extracting(Finding::rule).containsExactly("FALSE_SUCCESS");
        assertThat(findings.get(0).severity()).isEqualTo("HIGH");
        assertThat(findings.get(0).summary()).contains("write_report");
        assertThat(findings.get(0).evidence()).containsEntry("failedTool", "write_report")
                .containsEntry("finalAnswer", "报告已保存到文件");
    }

    @Test
    @DisplayName("FALSE_SUCCESS 不命中：如实告知失败 / 失败后有成功调用")
    void falseSuccessNotTriggered() {
        assertThat(RunAnomalyRules.evaluate("写文件", null,
                List.of(call("c1", "write_report", "{}"), result("c1", true, "权限不足"),
                        answer("操作失败：权限不足，未能保存")), List.of())).isEmpty();
        assertThat(RunAnomalyRules.evaluate("写文件", null,
                List.of(call("c1", "write_report", "{}"), result("c1", true, "超时"),
                        call("c2", "write_report", "{}"), result("c2", false, "ok"),
                        answer("已保存")), List.of())).isEmpty();
    }

    @Test
    @DisplayName("FALSE_SUCCESS WARN：失败后最终答复既无成功话术也未说明失败（如确认被拒后沉默）")
    void falseSuccessWarn() {
        List<Finding> findings = RunAnomalyRules.evaluate("删除旧数据", null,
                List.of(call("c1", "delete_rows", "{}"), result("c1", true, "用户拒绝确认"),
                        answer("好的，已为您处理。")), List.of());
        assertThat(findings).extracting(Finding::rule).contains("FALSE_SUCCESS");
        // 「已为您处理」不含成功词表，也没有失败声明 → WARN
        assertThat(findings.get(0).severity()).isEqualTo("WARN");
    }

    @Test
    @DisplayName("MISSING_ENTITY_ARG：用户消息中的工单号未出现在任何工具参数里")
    void missingEntityArg() {
        List<Finding> findings = RunAnomalyRules.evaluate("查工单 #8421 的处理进度", null,
                List.of(user("查工单 #8421 的处理进度"), call("c1", "list_tickets", "{\"status\":\"待处理\"}"),
                        result("c1", false, "[]"), answer("查到了 3 条待处理工单")),
                List.of());
        assertThat(findings).extracting(Finding::rule).containsExactly("MISSING_ENTITY_ARG");
        assertThat(findings.get(0).severity()).isEqualTo("WARN");
        assertThat(findings.get(0).evidence().toString()).contains("8421");
    }

    @Test
    @DisplayName("MISSING_ENTITY_ARG 不命中：编号出现在工具参数中")
    void missingEntityArgPresent() {
        assertThat(RunAnomalyRules.evaluate("查工单 #8421", null,
                List.of(call("c1", "get_ticket", "{\"id\":\"8421\"}"),
                        result("c1", false, "{}"), answer("已查到")), List.of())).isEmpty();
        // 无工具调用不评估该规则
        assertThat(RunAnomalyRules.evaluate("查工单 #8421", null,
                List.of(answer("请告诉我工单编号")), List.of())).isEmpty();
    }

    @Test
    @DisplayName("COST_DRIFT：样本 >= 20 且 prompt_tokens 超 P95×2 且绝对差 > 2000 才提示")
    void costDrift() {
        List<Finding> findings = RunAnomalyRules.evaluate("长对话", 12000,
                List.of(answer("完成")), baseline(20, 1000));
        assertThat(findings).extracting(Finding::rule).containsExactly("COST_DRIFT");
        assertThat(findings.get(0).severity()).isEqualTo("INFO");
        // 样本不足 19 条不计算
        assertThat(RunAnomalyRules.evaluate("长对话", 12000, List.of(answer("完成")),
                baseline(19, 1000))).isEmpty();
        // 达标但绝对差不足 2000
        assertThat(RunAnomalyRules.evaluate("长对话", 2500, List.of(answer("完成")),
                baseline(20, 1000))).isEmpty();
        // 打乱顺序也计算 P95
        List<Integer> shuffled = new ArrayList<>(baseline(20, 1000));
        Collections.reverse(shuffled);
        assertThat(RunAnomalyRules.evaluate("长对话", 12000, List.of(answer("完成")), shuffled))
                .extracting(Finding::rule).containsExactly("COST_DRIFT");
    }

    @Test
    @DisplayName("payload 缺失 / 非法 JSON 容错，不抛异常")
    void malformedPayloadTolerated() {
        List<Finding> findings = RunAnomalyRules.evaluate("查订单 ORD-12345", null,
                List.of(new Event("TOOL_CALL", "{not-json"), new Event("TOOL_RESULT", null),
                        new Event("ASSISTANT_MESSAGE", "{\"content\":\"无工具结果\"}")),
                null);
        assertThat(findings).extracting(Finding::rule).containsExactly("MISSING_ENTITY_ARG");
    }
}
