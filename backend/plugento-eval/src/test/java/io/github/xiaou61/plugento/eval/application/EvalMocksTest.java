package io.github.xiaou61.plugento.eval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.kernel.api.tool.ToolMockApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EvalMocksTest {

    @Test
    @DisplayName("解析 map 写法的 mock 工具与 HTTP 响应并规范化")
    void parsesMapForm() {
        Map<String, Object> raw = Map.of(
                "tools", Map.of(
                        "query_order", "订单已发货",
                        "pay", List.of(Map.of("output", "支付成功"), Map.of("output", "余额不足", "error", true)),
                        "refund", Map.of("description", "退款", "inputSchema", Map.of("type", "object"),
                                "responses", List.of("退款成功"))),
                "http", List.of(Map.of("match", "/orders/", "status", 200, "body", Map.of("status", "已发货"))));
        ToolMockApi.MockConfig config = EvalMocks.parse(raw);
        assertThat(config.tools()).hasSize(3);
        ToolMockApi.MockTool query = config.tools().stream().filter(t -> t.name().equals("query_order")).findFirst()
                .orElseThrow();
        assertThat(query.responses()).hasSize(1);
        assertThat(query.responses().get(0).output()).isEqualTo("订单已发货");
        ToolMockApi.MockTool pay = config.tools().stream().filter(t -> t.name().equals("pay")).findFirst()
                .orElseThrow();
        assertThat(pay.responses()).hasSize(2);
        assertThat(pay.responses().get(1).error()).isTrue();
        assertThat(config.http()).hasSize(1);
        assertThat(config.http().get(0).body()).contains("已发货");

        String canonical = EvalMocks.normalize(raw);
        assertThat(canonical).contains("query_order").contains("/orders/");
        assertThat(EvalMocks.toMap(canonical)).containsKeys("tools", "http");
    }

    @Test
    @DisplayName("解析数组写法的 mock 工具并校验非法配置")
    void parsesArrayFormAndRejectsInvalid() {
        Map<String, Object> raw = Map.of("tools", List.of(
                Map.of("name", "lookup", "inputSchema", Map.of("type", "object"), "responses", List.of("ok"))));
        ToolMockApi.MockConfig config = EvalMocks.parse(raw);
        assertThat(config.tools()).hasSize(1);
        assertThat(config.tools().get(0).name()).isEqualTo("lookup");

        assertThatThrownBy(() -> EvalMocks.parse(Map.of("tools", List.of(Map.of("name", "")))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EvalMocks.parse(Map.of("http", List.of(Map.of("status", 999)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EvalMocks.parse("not-a-map"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(EvalMocks.normalize(Map.of())).isNull();
    }
}
