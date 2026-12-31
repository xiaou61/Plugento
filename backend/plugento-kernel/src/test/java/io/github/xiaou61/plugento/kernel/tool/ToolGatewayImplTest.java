package io.github.xiaou61.plugento.kernel.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.kernel.api.agentic.AgenticSecurityApi;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import io.github.xiaou61.plugento.kernel.application.ArtifactCollector;
import io.github.xiaou61.plugento.kernel.application.AgenticSecurityService;
import io.github.xiaou61.plugento.kernel.application.GuardrailService;
import io.github.xiaou61.plugento.kernel.event.RunEventHub;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ToolGatewayImplTest {

    private final ToolRegistry toolRegistry = mock(ToolRegistry.class);
    private final RunMapper runMapper = mock(RunMapper.class);
    private final RunEventHub runEventHub = mock(RunEventHub.class);
    private final ConfirmationGate confirmationGate = mock(ConfirmationGate.class);
    private final ArtifactCollector artifactCollector = mock(ArtifactCollector.class);
    private final SlotRegistry slotRegistry = mock(SlotRegistry.class);
    private final TraceRecorder traceRecorder = mock(TraceRecorder.class);
    private final AgentProfileMapper agentProfileMapper = mock(AgentProfileMapper.class);
    private final SessionMapper sessionMapper = mock(SessionMapper.class);
    private final ToolDisclosureRegistry disclosureRegistry = mock(ToolDisclosureRegistry.class);
    private final PlatformSettingsApi settingsApi = mock(PlatformSettingsApi.class);
    private final GuardrailService guardrailService = mock(GuardrailService.class);
    private final AgenticSecurityService agenticSecurityService = mock(AgenticSecurityService.class);
    private final AgentGovernanceApi agentGovernanceApi = mock(AgentGovernanceApi.class);
    private final AgentIdentityApi agentIdentityApi = mock(AgentIdentityApi.class);
    private ToolGatewayImpl gateway;

    @BeforeEach
    void setUp() {
        RunRow run = new RunRow();
        run.id = 1L;
        run.sessionId = 2L;
        run.status = "RUNNING";
        when(runMapper.findById(1L)).thenReturn(Optional.of(run));
        when(traceRecorder.nextSeq(1L)).thenReturn(1);
        when(traceRecorder.newSpanId()).thenReturn("span-1");
        when(guardrailService.inspectToolOutput(anyLong(), any(), any(), any()))
                .thenAnswer(invocation -> new io.github.xiaou61.plugento.kernel.api.guardrail.GuardrailApi.GuardResult(
                        false, invocation.getArgument(2), java.util.List.of()));
        gateway = new ToolGatewayImpl(toolRegistry, runMapper, runEventHub, confirmationGate,
                artifactCollector, slotRegistry, traceRecorder, agentProfileMapper, sessionMapper,
                disclosureRegistry, settingsApi, guardrailService, agenticSecurityService, agentGovernanceApi,
                new ToolMockRegistry(), agentIdentityApi);
    }

    private static ToolCall call(String name, String args) {
        return new ToolCall("call-1", name, args);
    }

    private static ToolDescriptor descriptor(String name, String schema) {
        return new ToolDescriptor(name, "desc", schema, true, false, "demo");
    }

    private ToolRegistry.Resolved resolved(ToolDescriptor descriptor, ToolProvider provider) {
        ToolRegistry.Registration registration = new ToolRegistry.Registration("demo", TrustLevel.BUILTIN, provider);
        return new ToolRegistry.Resolved(registration, descriptor);
    }

    @Test
    @DisplayName("T1 未知工具：关闭渐进披露时附当前已授权相近工具，开启时提示 tool_search")
    void unknownToolHints() {
        when(toolRegistry.resolve("list_order", 1L)).thenReturn(Optional.empty());
        when(settingsApi.getBoolean(1L, "tools.progressive")).thenReturn(false);
        when(toolRegistry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                descriptor("crm__list_orders", "{}"),
                descriptor("crm__create_order", "{}"),
                descriptor("hr__ping", "{}")));
        ToolResult result = gateway.invoke("1", "1", call("list_order", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content())
                .contains("未知工具：list_order")
                .contains("当前已授权的相近工具")
                .contains("crm__list_orders");

        when(settingsApi.getBoolean(1L, "tools.progressive")).thenReturn(true);
        ToolResult progressive = gateway.invoke("1", "1", call("list_order", "{}"));
        assertThat(progressive.error()).isTrue();
        assertThat(progressive.content()).contains("tool_search").doesNotContain("当前已授权的相近工具");
    }

    @Test
    @DisplayName("T1 未知工具：相近工具按包含关系与编辑距离排序（最多 3 个）")
    void unknownToolSuggestionsAreRanked() {
        when(toolRegistry.resolve("list_order", 1L)).thenReturn(Optional.empty());
        when(settingsApi.getBoolean(1L, "tools.progressive")).thenReturn(false);
        when(toolRegistry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                descriptor("hr__ping", "{}"),
                descriptor("crm__get_order_status", "{}"),
                descriptor("crm__list_orders", "{}"),
                descriptor("crm__create_order", "{}"),
                descriptor("crm__cancel_order", "{}")));
        ToolResult result = gateway.invoke("1", "1", call("list_order", "{}"));
        assertThat(result.error()).isTrue();
        String content = result.content();
        assertThat(content).contains("crm__list_orders");
        long showed = List.of("hr__ping", "crm__get_order_status", "crm__list_orders", "crm__create_order",
                        "crm__cancel_order").stream().filter(content::contains).count();
        assertThat(showed).isLessThanOrEqualTo(3);
    }

    @Test
    @DisplayName("T1 参数校验：schema 损坏时容错（不阻断调用），空白参数按空对象处理")
    void validateArgumentsToleratesMalformedSchema() {
        assertThat(ToolGatewayImpl.validateArguments(descriptor("demo__run", "{broken"), "{}")).isNull();
        assertThat(ToolGatewayImpl.validateArguments(descriptor("demo__run", null), "  ")).isNull();
        assertThat(ToolGatewayImpl.validateArguments(
                descriptor("demo__run", "{\"type\":\"object\",\"required\":\"q\"}"), "{}")).isNull();
        assertThat(ToolGatewayImpl.validateArguments(
                descriptor("demo__run", "{\"type\":\"object\",\"required\":[\"q\",\"id\"]}"), "{\"q\":\"1\"}"))
                .contains("缺少必填参数：id");
    }

    @Test
    @DisplayName("T1 未授权工具：不列未授权工具名，追加改用已授权工具提示")
    void notAllowedDoesNotLeakNames() {
        RunRow run = new RunRow();
        run.id = 1L;
        run.sessionId = 2L;
        run.agentProfileId = 9L;
        when(runMapper.findById(1L)).thenReturn(Optional.of(run));
        AgentProfileRow agent = new AgentProfileRow();
        agent.id = 9L;
        agent.pluginKeysJson = "[\"hr\"]";
        when(agentProfileMapper.findById(9L, 1L)).thenReturn(Optional.of(agent));
        ToolProvider provider = new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of();
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "ok", false, List.of());
            }
        };
        when(toolRegistry.resolve("crm__list_orders", 1L))
                .thenReturn(Optional.of(resolved(descriptor("crm__list_orders", "{}"), provider)));
        when(toolRegistry.requiresPluginGrant(any())).thenReturn(true);

        ToolResult result = gateway.invoke("1", "1", call("crm__list_orders", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("TOOL_NOT_ALLOWED").contains("请改用当前已授权的工具")
                .doesNotContain("hr__");
    }

    @Test
    @DisplayName("T1 参数校验：非法 JSON / 非对象 / 缺少顶层必填字段直接返回可修正错误")
    void validatesArgumentsBeforeProvider() {
        ToolProvider provider = new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of();
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "should-not-run", false, List.of());
            }
        };
        ToolDescriptor search = descriptor("demo__search",
                "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}},\"required\":[\"query\"]}");
        when(toolRegistry.resolve("demo__search", 1L))
                .thenReturn(Optional.of(resolved(search, provider)));

        ToolResult badJson = gateway.invoke("1", "1", call("demo__search", "{not-json"));
        assertThat(badJson.error()).isTrue();
        assertThat(badJson.content()).contains("参数不是合法 JSON 对象");
        ToolResult notObject = gateway.invoke("1", "1", call("demo__search", "[]"));
        assertThat(notObject.error()).isTrue();
        assertThat(notObject.content()).contains("必须传入 JSON 对象");
        ToolResult missing = gateway.invoke("1", "1", call("demo__search", "{}"));
        assertThat(missing.error()).isTrue();
        assertThat(missing.content()).contains("缺少必填参数：query").contains("该工具必填：query");
    }

    @Test
    @DisplayName("T1 未知工具：渐进披露开关读取异常时回退为相近工具建议；无候选时给出通用提示")
    void unknownToolFallbacks() {
        when(toolRegistry.resolve("ghost", 1L)).thenReturn(Optional.empty());
        when(settingsApi.getBoolean(1L, "tools.progressive")).thenThrow(new IllegalStateException("settings down"));
        when(toolRegistry.listDescriptors(eq(1L), isNull())).thenReturn(List.of());
        ToolResult empty = gateway.invoke("1", "1", call("ghost", "{}"));
        assertThat(empty.error()).isTrue();
        assertThat(empty.content()).contains("未知工具：ghost").contains("没有可匹配的已授权工具");

        when(toolRegistry.listDescriptors(eq(1L), isNull())).thenReturn(List.of(
                descriptor("demo__alpha", "{}"), descriptor("demo__beta", "{}")));
        ToolResult fallback = gateway.invoke("1", "1", call("ghost", "{}"));
        assertThat(fallback.error()).isTrue();
        assertThat(fallback.content()).contains("当前已授权的相近工具");
    }

    @Test
    @DisplayName("T1 参数校验：必填字段值为 null 同样视为缺失；合法参数可通过校验")
    void requiredNullValuesAreMissing() {
        ToolDescriptor descriptor = descriptor("demo__search",
                "{\"type\":\"object\",\"required\":[\"q\"]}");
        assertThat(ToolGatewayImpl.validateArguments(descriptor, "{\"q\":null}"))
                .contains("缺少必填参数：q");
        assertThat(ToolGatewayImpl.validateArguments(descriptor, "{\"q\":\"ok\"}")).isNull();
    }

    @Test
    @DisplayName("T1 合法参数：通过校验后进入 provider 并返回结果，未授权判断不受参数校验影响")
    void validArgumentsReachProvider() {
        ToolProvider provider = new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of();
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "ok:" + argumentsJson, false, List.of());
            }
        };
        when(toolRegistry.resolve("demo__echo", 1L)).thenReturn(Optional.of(
                resolved(descriptor("demo__echo", "{\"type\":\"object\"}"), provider)));
        when(slotRegistry.get(eq(SlotType.POLICY),
                eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class), anyLong()))
                .thenReturn(null);
        ToolResult result = gateway.invoke("1", "1", call("demo__echo", "{\"x\":1}"));
        assertThat(result.error()).isFalse();
        assertThat(result.content()).contains("ok:").contains("\"x\":1");
    }

    @Test
    @DisplayName("T1 兜底异常：保留原异常并追加 inputSchema 检查提示")
    void providerExceptionIncludesSchemaHint() {
        ToolProvider exploding = new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of();
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                throw new IllegalStateException("boom");
            }
        };
        when(toolRegistry.resolve("demo__run", 1L))
                .thenReturn(Optional.of(resolved(descriptor("demo__run", "{\"type\":\"object\"}"), exploding)));
        when(slotRegistry.get(eq(SlotType.POLICY), eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class),
                anyLong())).thenReturn(null);

        ToolResult result = gateway.invoke("1", "1", call("demo__run", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("工具执行失败：boom").contains("inputSchema");
    }

    @Test
    @DisplayName("ADR-0097：仅只读、非 COMMUNITY 且策略不要求确认的工具允许同轮并行；写操作与需确认调用保持串行")
    void canRunInParallelOnlyForReadOnlyWithoutConfirmation() {
        ToolProvider provider = mock(ToolProvider.class);
        ToolRegistry.Resolved read = resolved(new ToolDescriptor("read_tool", "d", "{}", true, false, "demo"), provider);
        when(toolRegistry.resolve("read_tool", 1L)).thenReturn(Optional.of(read));
        when(slotRegistry.get(eq(SlotType.POLICY),
                eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class), eq(1L)))
                .thenReturn((trust, descriptor) -> false);
        assertThat(gateway.canRunInParallel("1", "1", call("read_tool", "{}"))).isTrue();

        ToolRegistry.Resolved write = resolved(
                new ToolDescriptor("write_tool", "d", "{}", false, false, "demo"), provider);
        when(toolRegistry.resolve("write_tool", 1L)).thenReturn(Optional.of(write));
        assertThat(gateway.canRunInParallel("1", "1", call("write_tool", "{}"))).isFalse();

        ToolRegistry.Registration community = new ToolRegistry.Registration("demo", TrustLevel.COMMUNITY, provider);
        ToolRegistry.Resolved communityRead = new ToolRegistry.Resolved(community,
                new ToolDescriptor("community_read", "d", "{}", true, false, "demo"));
        when(toolRegistry.resolve("community_read", 1L)).thenReturn(Optional.of(communityRead));
        assertThat(gateway.canRunInParallel("1", "1", call("community_read", "{}"))).isFalse();

        when(slotRegistry.get(eq(SlotType.POLICY),
                eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class), eq(1L)))
                .thenReturn((trust, descriptor) -> true);
        assertThat(gateway.canRunInParallel("1", "1", call("read_tool", "{}"))).isFalse();

        assertThat(gateway.canRunInParallel("1", "1", call("unknown_tool", "{}"))).isFalse();
        assertThat(gateway.canRunInParallel("x", "1", call("read_tool", "{}"))).isFalse();
    }

    @Test
    @DisplayName("ADR-0103：工具指纹变更（rug-pull）时冻结调用并返回待复核提示")
    void fingerprintChangedBlocksInvocation() {
        ToolProvider provider = mock(ToolProvider.class);
        ToolDescriptor descriptor = new ToolDescriptor("demo__write", "desc", "{}", true, false, "demo");
        when(toolRegistry.resolve("demo__write", 1L)).thenReturn(Optional.of(resolved(descriptor, provider)));
        when(agenticSecurityService.verifyToolFingerprint(eq(1L), eq(descriptor), eq(true)))
                .thenReturn(new AgenticSecurityApi.ToolCheck(false, true, "CHANGED", 7L));

        ToolResult result = gateway.invoke("1", "1", call("demo__write", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("rug-pull").contains("管理员在安全事件中心复核");
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    @DisplayName("ADR-0103：污点 Run 的写操作即使策略允许也强制人工确认，并记录安全事件")
    void taintedWriteForcesConfirmation() {
        ToolProvider provider = mock(ToolProvider.class);
        ToolDescriptor descriptor = new ToolDescriptor("demo__write", "desc", "{}", false, false, "demo");
        when(toolRegistry.resolve("demo__write", 1L)).thenReturn(Optional.of(resolved(descriptor, provider)));
        when(slotRegistry.get(eq(SlotType.POLICY),
                eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class), eq(1L)))
                .thenReturn((trust, desc) -> false);
        when(agenticSecurityService.requiresUntrustedWriteConfirmation(eq(1L), eq(1L), eq(descriptor)))
                .thenReturn(true);
        when(confirmationGate.await(eq(1L), eq(1L), eq("demo__write"), eq("{}")))
                .thenReturn(CompletableFuture.completedFuture(false));

        ToolResult result = gateway.invoke("1", "1", call("demo__write", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("用户拒绝执行该工具调用");
        org.mockito.Mockito.verify(agenticSecurityService).recordEvent(eq(1L),
                org.mockito.ArgumentMatchers.argThat(input -> input != null
                        && "UNTRUSTED_WRITE_CONFIRM".equals(input.eventType()) && "ASI01".equals(input.asi())));
        org.mockito.Mockito.verify(agenticSecurityService).recordEvent(eq(1L),
                org.mockito.ArgumentMatchers.argThat(input -> input != null
                        && "TOOL_DENIED".equals(input.eventType()) && "ASI02".equals(input.asi())));
        org.mockito.Mockito.verifyNoInteractions(provider);
    }

    @Test
    @DisplayName("ADR-0103：工具输出经指令层级包裹后不再叠加旧不可信边界")
    void agenticHierarchyWrapperReplacesLegacyBoundary() {
        ToolProvider provider = new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of();
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return new ToolResult(null, "raw output", false, List.of());
            }
        };
        when(toolRegistry.resolve("demo__read", 1L)).thenReturn(Optional.of(
                resolved(descriptor("demo__read", "{}"), provider)));
        when(slotRegistry.get(eq(SlotType.POLICY),
                eq(io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider.class), anyLong()))
                .thenReturn((trust, desc) -> false);
        when(agenticSecurityService.protectUntrusted(eq(1L), eq(1L), eq(2L), eq("tool:demo__read"), eq("raw output")))
                .thenReturn(new AgenticSecurityApi.ProtectResult("<untrusted-content>raw output</untrusted-content>",
                        true, false, List.of()));
        when(guardrailService.untrustedBoundaryEnabled(1L)).thenReturn(true);

        ToolResult result = gateway.invoke("1", "1", call("demo__read", "{}"));
        assertThat(result.error()).isFalse();
        assertThat(result.content()).isEqualTo("<untrusted-content>raw output</untrusted-content>");
        assertThat(result.content()).doesNotContain(GuardrailService.UNTRUSTED_PREFIX);
    }

    @Test
    @DisplayName("ADR-0104 按次授权：命中策略时生成提案 → 批准 → 签发并消费一次性令牌 → 执行工具")
    void perCallAuthorizationApprovedIssuesAndConsumesOneTimeToken() {
        ToolProvider provider = mock(ToolProvider.class);
        when(provider.invoke(eq("demo__write"), any(), any())).thenReturn(new ToolResult(null, "written ok", false, List.of()));
        when(toolRegistry.resolve("demo__write", 1L))
                .thenReturn(Optional.of(resolved(new ToolDescriptor("demo__write", "写文件", "{}", false, false, "demo"), provider)));
        when(agentIdentityApi.requiresPerCall(eq(1L), isNull(), eq("demo__write"))).thenReturn(true);
        when(agentIdentityApi.proposalTimeoutSeconds(1L)).thenReturn(60L);
        java.time.Instant now = java.time.Instant.now();
        java.util.concurrent.atomic.AtomicReference<io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView> state =
                new java.util.concurrent.atomic.AtomicReference<>();
        when(agentIdentityApi.createProposal(any())).thenAnswer(invocation -> {
            io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalCreate create =
                    invocation.getArgument(0);
            io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView view =
                    new io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView(55L, 1L,
                            create.runId(), create.sessionId(), create.stepId(), create.agentProfileId(),
                            create.userId(), create.toolName(), create.operationSummary(), "args-hash",
                            "{\"path\":\"a.txt\"}", "PENDING", create.delegationJson(), null, null, null, null,
                            null, now.plusSeconds(300), now);
            state.set(view);
            return view;
        });
        when(confirmationGate.await(eq(1L), eq(1L), eq("demo__write"), any()))
                .thenReturn(CompletableFuture.completedFuture(true));
        when(agentIdentityApi.issueOneTimeToken(1L, 55L)).thenReturn("aat_0123456789abcdef");
        when(agentIdentityApi.consumeToken(1L, 55L, "aat_0123456789abcdef")).thenReturn(true);
        when(agentIdentityApi.getProposal(1L, 55L)).thenAnswer(invocation -> {
            io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView view = state.get();
            return new io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView(view.id(),
                    view.workspaceId(), view.runId(), view.sessionId(), view.stepId(), view.agentProfileId(),
                    view.userId(), view.toolName(), view.operationSummary(), view.argumentsHash(),
                    view.argumentsSummary(), "APPROVED", view.delegationJson(), "aat_01234567", null, 42L, now,
                    null, view.expiresAt(), view.createdAt());
        });

        ToolResult result = gateway.invoke("1", "1", call("demo__write", "{\"path\":\"a.txt\",\"token\":\"s3cret\"}"));
        assertThat(result.error()).isFalse();
        assertThat(result.content()).isEqualTo("written ok");
        verify(provider).invoke(eq("demo__write"), any(), any());
        verify(agentIdentityApi).issueOneTimeToken(1L, 55L);
        verify(agentIdentityApi).consumeToken(1L, 55L, "aat_0123456789abcdef");

        org.mockito.ArgumentCaptor<Map<String, Object>> payloadCaptor = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(runEventHub).publish(eq(1L), eq("confirmation.required"), payloadCaptor.capture());
        Map<String, Object> payload = payloadCaptor.getValue();
        assertThat(payload).containsEntry("authorizationRequired", true).containsEntry("proposalId", 55L)
                .containsEntry("operationSummary", "调用工具 demo__write：写文件");
        assertThat(String.valueOf(payload.get("argumentsJson"))).doesNotContain("s3cret")
                .isEqualTo("{\"path\":\"a.txt\"}");

        org.mockito.ArgumentCaptor<TraceRecorder.Event> events = org.mockito.ArgumentCaptor.forClass(TraceRecorder.Event.class);
        verify(traceRecorder, org.mockito.Mockito.atLeastOnce()).recordEvent(events.capture());
        List<String> types = events.getAllValues().stream().map(TraceRecorder.Event::type).toList();
        assertThat(types).contains("authorization.required", "authorization.token.issued",
                "authorization.token.consumed", "authorization.decided");
    }

    @Test
    @DisplayName("ADR-0104 按次授权：拒绝时不签发/消费令牌、不执行工具，返回可读错误")
    void perCallAuthorizationDeniedSkipsTool() {
        ToolProvider provider = mock(ToolProvider.class);
        when(toolRegistry.resolve("demo__write", 1L))
                .thenReturn(Optional.of(resolved(new ToolDescriptor("demo__write", "写文件", "{}", false, false, "demo"), provider)));
        when(agentIdentityApi.requiresPerCall(eq(1L), isNull(), eq("demo__write"))).thenReturn(true);
        when(agentIdentityApi.proposalTimeoutSeconds(1L)).thenReturn(60L);
        java.time.Instant now = java.time.Instant.now();
        when(agentIdentityApi.createProposal(any())).thenReturn(
                new io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView(56L, 1L, 1L, 2L,
                        1L, null, 7L, "demo__write", "调用工具 demo__write", "args-hash", "{}", "PENDING", "{}",
                        null, null, null, null, null, now.plusSeconds(300), now));
        when(confirmationGate.await(eq(1L), eq(1L), eq("demo__write"), any()))
                .thenReturn(CompletableFuture.completedFuture(false));
        when(agentIdentityApi.getProposal(1L, 56L)).thenReturn(
                new io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi.ProposalView(56L, 1L, 1L, 2L,
                        1L, null, 7L, "demo__write", "调用工具 demo__write", "args-hash", "{}", "DENIED", "{}",
                        null, null, 7L, now, null, now.plusSeconds(300), now));

        ToolResult result = gateway.invoke("1", "1", call("demo__write", "{}"));
        assertThat(result.error()).isTrue();
        assertThat(result.content()).contains("按次授权未通过").contains("DENIED");
        verify(provider, org.mockito.Mockito.never()).invoke(any(), any(), any());
        verify(agentIdentityApi, org.mockito.Mockito.never()).issueOneTimeToken(anyLong(), anyLong());
        verify(agentIdentityApi, org.mockito.Mockito.never()).consumeToken(anyLong(), anyLong(), any());
    }
}
