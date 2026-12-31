package io.github.xiaou61.plugento.kernel.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolDiscoveryToolProviderTest {

    private ToolDiscoveryToolProvider provider;

    @BeforeEach
    void setUp() {
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        ToolRegistry registry = mock(ToolRegistry.class);
        AgentProfileMapper agentMapper = mock(AgentProfileMapper.class);
        when(settings.getBoolean(1L, "tools.progressive")).thenReturn(true);
        when(registry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                new ToolDescriptor("crm__get_order_status", "查询订单状态", "{\"type\":\"object\"}",
                        true, false, "crm", List.of("查订单", "订单状态")),
                new ToolDescriptor("crm__list_users", "列出用户", "{\"type\":\"object\"}",
                        true, false, "crm")));
        provider = new ToolDiscoveryToolProvider(settings, registry, agentMapper);
    }

    private ToolInvocationContext context() {
        return new ToolInvocationContext(1L, 2L, 3L, "call-1");
    }

    @Test
    @DisplayName("T2 拆词与下划线归一化：order status 命中 get_order_status")
    void searchSplitsWordsAndNormalizesUnderscore() {
        ToolResult result = provider.invoke("tool_search", "{\"query\":\"order status\"}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("crm__get_order_status").doesNotContain("crm__list_users");
        assertThat(result.content()).contains("\"aliases\":[\"查订单\",\"订单状态\"]");
    }

    @Test
    @DisplayName("T2 别名检索：中文业务词 查订单 命中声明别名的工具")
    void searchMatchesAliases() {
        ToolResult result = provider.invoke("tool_search", "{\"query\":\"查订单\"}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("crm__get_order_status");
    }

    @Test
    @DisplayName("T2 标点拆词与排序：全名命中的工具排在仅描述命中的工具之前")
    void searchSplitsPunctuationAndRanksNameFirst() {
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        ToolRegistry registry = mock(ToolRegistry.class);
        AgentProfileMapper agentMapper = mock(AgentProfileMapper.class);
        when(settings.getBoolean(1L, "tools.progressive")).thenReturn(true);
        when(registry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                new ToolDescriptor("demo__list_orders", "订单列表 status 过滤", "{}", true, false, "demo"),
                new ToolDescriptor("demo__order_status", "查询订单状态", "{}", true, false, "demo")));
        ToolDiscoveryToolProvider local = new ToolDiscoveryToolProvider(settings, registry, agentMapper);
        ToolResult result = local.invoke("tool_search", "{\"query\":\"order,status\"}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content().indexOf("demo__order_status"))
                .isLessThan(result.content().indexOf("demo__list_orders"));
    }

    @Test
    @DisplayName("T2 拆词要求每个词都命中：任一 token 未命中返回空列表")
    void searchRequiresAllTokens() {
        ToolResult result = provider.invoke("tool_search", "{\"query\":\"order missing\"}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("\"total\":0");
    }

    @Test
    @DisplayName("模块内置发现工具携带中文别名，可按业务词检索")
    void builtinDiscoveryToolsCarryAliases() {
        assertThat(provider.listTools()).extracting(ToolDescriptor::name)
                .containsExactly("tool_search", "tool_describe");
        assertThat(provider.listTools().get(0).aliases()).contains("工具搜索");
        assertThat(provider.listTools().get(1).aliases()).contains("查看工具");
    }

    @Test
    @DisplayName("查询为空且未传 namespace 返回参数错误；namespace 索引只返回名称与截断描述")
    void searchRequiresQueryOrNamespace() {
        ToolResult missing = provider.invoke("tool_search", "{}", context());
        assertThat(missing.error()).isFalse();
        assertThat(missing.content()).contains("\"error\":\"tool_search 需要 query 或 namespace\"");

        ToolResult ns = provider.invoke("tool_search", "{\"namespace\":\"crm\"}", context());
        assertThat(ns.error()).isFalse();
        assertThat(ns.content()).contains("\"total\":2").contains("crm__get_order_status")
                .doesNotContain("inputSchemaJson");
    }

    @Test
    @DisplayName("limit 夹在 1~20；非法 JSON 参数返回参数错误")
    void searchLimitAndInvalidArgs() {
        ToolResult zero = provider.invoke("tool_search", "{\"query\":\"order\",\"limit\":0}", context());
        assertThat(zero.error()).isFalse();
        assertThat(zero.content()).contains("crm__get_order_status");
        ToolResult huge = provider.invoke("tool_search", "{\"query\":\"crm\",\"limit\":999}", context());
        assertThat(huge.error()).isFalse();
        ToolResult bad = provider.invoke("tool_search", "{not-json", context());
        assertThat(bad.content()).contains("工具参数不是合法 JSON");
    }

    @Test
    @DisplayName("tool_describe 单次最多 10 个；空 names 返回参数错误")
    void describeLimits() {
        ToolResult empty = provider.invoke("tool_describe", "{\"names\":[]}", context());
        assertThat(empty.content()).contains("names 需为非空字符串数组");
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < 11; i++) {
            if (i > 0) {
                names.append(',');
            }
            names.append("\"t").append(i).append("\"");
        }
        ToolResult tooMany = provider.invoke("tool_describe", "{\"names\":[" + names + "]}", context());
        assertThat(tooMany.content()).contains("tool_describe 单次最多 10 个工具");
    }

    @Test
    @DisplayName("T2 混合命中：部分 token 命中名称、部分命中描述时仍可返回（排最后）")
    void searchMixedTokens() {
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        ToolRegistry registry = mock(ToolRegistry.class);
        AgentProfileMapper agentMapper = mock(AgentProfileMapper.class);
        when(settings.getBoolean(1L, "tools.progressive")).thenReturn(true);
        when(registry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                new ToolDescriptor("demo__get_order", "按编号返回订单状态", "{}", true, false, "demo")));
        ToolDiscoveryToolProvider local = new ToolDiscoveryToolProvider(settings, registry, agentMapper);
        ToolResult result = local.invoke("tool_search", "{\"query\":\"order 状态\"}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("demo__get_order").contains("\"total\":1");
    }

    @Test
    @DisplayName("namespace 与 query 组合过滤；namespace 不匹配返回空结果")
    void namespaceCombinedWithQuery() {
        ToolResult hit = provider.invoke("tool_search",
                "{\"query\":\"order\",\"namespace\":\"crm\"}", context());
        assertThat(hit.content()).contains("crm__get_order_status");
        ToolResult miss = provider.invoke("tool_search",
                "{\"query\":\"order\",\"namespace\":\"hr\"}", context());
        assertThat(miss.content()).contains("\"total\":0");
    }

    @Test
    @DisplayName("别名匹配大小写不敏感，多个 token 可分别命中别名")
    void aliasesAreCaseInsensitive() {
        PlatformSettingsApi settings = mock(PlatformSettingsApi.class);
        ToolRegistry registry = mock(ToolRegistry.class);
        AgentProfileMapper agentMapper = mock(AgentProfileMapper.class);
        when(settings.getBoolean(1L, "tools.progressive")).thenReturn(true);
        when(registry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                new ToolDescriptor("demo__lookup", "查询", "{}", true, false, "demo",
                        List.of("Order Status", "查订单"))));
        ToolDiscoveryToolProvider local = new ToolDiscoveryToolProvider(settings, registry, agentMapper);
        ToolResult upper = local.invoke("tool_search", "{\"query\":\"ORDER STATUS\"}", context());
        assertThat(upper.content()).contains("demo__lookup");
        ToolResult mixed = local.invoke("tool_search", "{\"query\":\"order 查订单\"}", context());
        assertThat(mixed.content()).contains("demo__lookup");
    }

    @Test
    @DisplayName("tool_describe 一次可展开多个工具；非对象 JSON 参数返回参数错误")
    void describeMultipleAndNonObjectArgs() {
        ToolResult both = provider.invoke("tool_describe",
                "{\"names\":[\"crm__get_order_status\",\"crm__list_users\"]}", context());
        assertThat(both.error()).isFalse();
        assertThat(both.content()).contains("crm__get_order_status").contains("crm__list_users");
        ToolResult nonObject = provider.invoke("tool_search", "[]", context());
        assertThat(nonObject.error()).isFalse();
        assertThat(nonObject.content()).contains("tool_search 需要 query 或 namespace");
    }

    @Test
    @DisplayName("T1 tool_describe 未命中保留统一话术并追加 tool_search 提示")
    void describeMissAddsHint() {
        ToolResult result = provider.invoke("tool_describe", "{\"names\":[\"crm__missing\"]}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content())
                .contains("\"error\":\"工具不存在或未授权\"")
                .contains("\"hint\":\"可用 tool_search 按关键词检索，或传 namespace 列出索引\"");
    }

    @Test
    @DisplayName("tool_describe 返回项携带 aliases 字段")
    void describeReturnsAliases() {
        ToolResult result = provider.invoke("tool_describe",
                "{\"names\":[\"crm__get_order_status\"]}", context());
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("crm__get_order_status").contains("\"aliases\":[\"查订单\",\"订单状态\"]");
    }
}
