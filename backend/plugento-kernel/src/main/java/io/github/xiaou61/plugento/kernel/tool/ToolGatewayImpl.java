package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.agentic.AgenticSecurityApi;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import io.github.xiaou61.plugento.kernel.api.guardrail.GuardrailApi;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ModuleToolProvider;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.application.ArtifactCollector;
import io.github.xiaou61.plugento.kernel.application.AgentProfileService;
import io.github.xiaou61.plugento.kernel.application.AgenticSecurityService;
import io.github.xiaou61.plugento.kernel.application.GuardrailService;
import io.github.xiaou61.plugento.kernel.event.RunEventHub;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.api.trace.TraceIds;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 工具网关：所有工具调用都必须经过这里——策略判定、人工确认、事件推送、产出收集；
 * 轨迹通过 TraceRecorder 异步入队，不在热路径同步写步骤表。
 */
@Service
public class ToolGatewayImpl implements ToolGateway {

    private final ToolRegistry toolRegistry;
    private final RunMapper runMapper;
    private final RunEventHub runEventHub;
    private final ConfirmationGate confirmationGate;
    private final ArtifactCollector artifactCollector;
    private final SlotRegistry slotRegistry;
    private final TraceRecorder traceRecorder;
    private final AgentProfileMapper agentProfileMapper;
    private final SessionMapper sessionMapper;
    private final ToolDisclosureRegistry disclosureRegistry;
    private final PlatformSettingsApi settingsApi;
    private final GuardrailService guardrailService;
    private final AgenticSecurityService agenticSecurityService;
    private final AgentGovernanceApi agentGovernanceApi;
    private final ToolMockRegistry toolMockRegistry;
    private final AgentIdentityApi agentIdentityApi;

    public ToolGatewayImpl(ToolRegistry toolRegistry,
            RunMapper runMapper,
            RunEventHub runEventHub,
            ConfirmationGate confirmationGate,
            ArtifactCollector artifactCollector,
            SlotRegistry slotRegistry,
            TraceRecorder traceRecorder,
            AgentProfileMapper agentProfileMapper,
            SessionMapper sessionMapper,
            ToolDisclosureRegistry disclosureRegistry,
            PlatformSettingsApi settingsApi,
            GuardrailService guardrailService,
            AgenticSecurityService agenticSecurityService,
            AgentGovernanceApi agentGovernanceApi,
            ToolMockRegistry toolMockRegistry,
            AgentIdentityApi agentIdentityApi) {
        this.toolRegistry = toolRegistry;
        this.runMapper = runMapper;
        this.runEventHub = runEventHub;
        this.confirmationGate = confirmationGate;
        this.artifactCollector = artifactCollector;
        this.slotRegistry = slotRegistry;
        this.traceRecorder = traceRecorder;
        this.agentProfileMapper = agentProfileMapper;
        this.sessionMapper = sessionMapper;
        this.disclosureRegistry = disclosureRegistry;
        this.settingsApi = settingsApi;
        this.guardrailService = guardrailService;
        this.agenticSecurityService = agenticSecurityService;
        this.agentGovernanceApi = agentGovernanceApi;
        this.toolMockRegistry = toolMockRegistry;
        this.agentIdentityApi = agentIdentityApi;
    }

    @Override
    public boolean canRunInParallel(String runIdText, String workspaceIdText, ToolCall call) {
        if (call == null || call.name() == null || call.name().isBlank()) {
            return false;
        }
        Long workspaceIdValue = Utils.parseLongOrNull(workspaceIdText);
        if (workspaceIdValue == null) {
            return false;
        }
        long workspaceId = workspaceIdValue;
        try {
            var resolvedOpt = toolRegistry.resolve(call.name(), workspaceId);
            if (resolvedOpt.isEmpty()) {
                return false;
            }
            ToolRegistry.Resolved resolved = resolvedOpt.get();
            TrustLevel trustLevel = resolved.registration().trustLevel();
            if (trustLevel == null || trustLevel == TrustLevel.COMMUNITY) {
                return false;
            }
            if (resolved.descriptor() == null || !resolved.descriptor().readOnly()) {
                return false;
            }
            return !policyRequiresConfirmation(workspaceId, trustLevel, resolved.descriptor());
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public ToolResult invoke(String runIdText, String workspaceIdText, ToolCall call) {
        Long runIdValue = Utils.parseLongOrNull(runIdText);
        Long workspaceIdValue = Utils.parseLongOrNull(workspaceIdText);
        if (runIdValue == null || workspaceIdValue == null) {
            return new ToolResult(call.id(), "工具调用上下文无效", true, List.of());
        }
        long runId = runIdValue;
        long workspaceId = workspaceIdValue;
        RunRow run = runMapper.findById(runId).orElse(null);
        if (run == null) {
            return new ToolResult(call.id(), "Run 不存在", true, List.of());
        }
        // 评测模拟环境（ADR-0106）：该会话注册的 mock 工具/HTTP 优先于真实工具解析
        if (run.sessionId != null && call != null) {
            ToolResult mocked = toolMockRegistry.tryInvoke(run.sessionId, call);
            if (mocked != null) {
                return mocked;
            }
        }
        AgentProfileRow agentProfile = run.agentProfileId == null ? null
                : agentProfileMapper.findById(run.agentProfileId, workspaceId).orElse(null);
        List<String> allowedPlugins = agentProfile == null ? null
                : AgentProfileService.parsePluginKeys(agentProfile.pluginKeysJson);
        var resolvedOpt = toolRegistry.resolve(call.name(), workspaceId);
        if (resolvedOpt.isEmpty()) {
            return new ToolResult(call.id(),
                    "未知工具：" + call.name() + unknownToolHint(workspaceId, allowedPlugins, call.name()),
                    true, List.of());
        }
        ToolRegistry.Resolved resolved = resolvedOpt.get();
        if (run.agentProfileId != null) {
            boolean allowed = !toolRegistry.requiresPluginGrant(resolved.registration())
                    || AgentProfileService.pluginAllowed(agentProfile, resolved.registration().extensionId());
            if (!allowed) {
                recordSecurityEvent(workspaceId, "TOOL_NOT_ALLOWED", "ASI03", "MEDIUM",
                        "Agent 未授权调用插件工具：" + call.name(),
                        Map.of("toolName", call.name(), "reason", "TOOL_NOT_ALLOWED"), runId, run.sessionId);
                return new ToolResult(call.id(),
                        "当前 Agent 未授权调用该插件工具（TOOL_NOT_ALLOWED）：" + call.name()
                                + "。请改用当前已授权的工具（可用工具见系统提示词【可用工具目录】）。",
                        true, List.of());
            }
        }
        boolean pluginTool = !(resolved.registration().provider() instanceof ModuleToolProvider);
        AgenticSecurityApi.ToolCheck fingerprintCheck = agenticSecurityService.verifyToolFingerprint(
                workspaceId, resolved.descriptor(), pluginTool);
        if (fingerprintCheck != null && !fingerprintCheck.allowed()) {
            return new ToolResult(call.id(),
                    "工具「" + call.name() + "」的描述或参数 Schema 已发生变更（疑似工具投毒 / rug-pull），"
                            + "已冻结调用并等待管理员在安全事件中心复核",
                    true, List.of());
        }
        String argumentError = validateArguments(resolved.descriptor(), call.argumentsJson());
        if (argumentError != null) {
            return new ToolResult(call.id(), argumentError, true, List.of());
        }
        ConfirmationDecision confirmation = resolveConfirmation(workspaceId, run, resolved);
        boolean needsConfirmation = confirmation.confirmRequired();
        boolean dualConfirm = confirmation.dualConfirm();
        boolean taintForcedConfirmation = false;
        if (!needsConfirmation && agenticSecurityService.requiresUntrustedWriteConfirmation(
                workspaceId, runId, resolved.descriptor())) {
            needsConfirmation = true;
            taintForcedConfirmation = true;
        }
        boolean perCallRequired = false;
        try {
            perCallRequired = agentIdentityApi.requiresPerCall(workspaceId, run.agentProfileId, call.name());
        } catch (RuntimeException ignored) {
            // 按次授权判定异常时保持既有确认策略，不阻断工具调用
        }

        Instant startedAt = Instant.now();
        int seq = traceRecorder.nextSeq(runId);
        long stepId = seq;
        String traceId = TraceIds.traceId(runId);
        String spanId = traceRecorder.newSpanId();
        String requestSummary = requestJson(call.argumentsJson());
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("trustLevel", String.valueOf(resolved.registration().trustLevel()));
        attributes.put("needsConfirmation", perCallRequired || needsConfirmation);
        attributes.put("dualConfirmation", dualConfirm);
        if (confirmation.autonomyLevel() != null) {
            attributes.put("autonomyLevel", confirmation.autonomyLevel());
        }
        if (taintForcedConfirmation) {
            attributes.put("taintForcedConfirmation", true);
            recordSecurityEvent(workspaceId, "UNTRUSTED_WRITE_CONFIRM", "ASI01", "MEDIUM",
                    "来自不可信上下文的写操作已强制人工确认：" + call.name(),
                    Map.of("toolName", call.name(), "runId", runId), runId, run.sessionId);
        }

        if (perCallRequired) {
            Long runUserId = userId(run);
            long sessionIdValue = run.sessionId == null ? 0L : run.sessionId;
            long agentIdValue = run.agentProfileId == null ? 0L : run.agentProfileId;
            Map<String, Object> delegation = new LinkedHashMap<>();
            delegation.put("human", Map.of("userId", runUserId == null ? 0L : runUserId));
            delegation.put("session", Map.of("sessionId", sessionIdValue));
            delegation.put("agent", Map.of("agentProfileId", agentIdValue));
            delegation.put("tool", Map.of("name", call.name()));
            delegation.put("runId", runId);
            delegation.put("traceId", traceId);
            String delegationJson = Utils.stringify(delegation);
            attributes.put("perCallAuthorization", true);
            attributes.put("delegationHumanUserId", runUserId == null ? 0L : runUserId);
            attributes.put("delegationSessionId", sessionIdValue);
            attributes.put("delegationAgentProfileId", agentIdValue);
            attributes.put("delegationTool", call.name());
            attributes.put("delegationJson", delegationJson);
            String description = resolved.descriptor() == null ? null : resolved.descriptor().description();
            String operationSummary = "调用工具 " + call.name()
                    + (description == null || description.isBlank() ? "" : "：" + description);
            AgentIdentityApi.ProposalView proposal = agentIdentityApi.createProposal(
                    new AgentIdentityApi.ProposalCreate(workspaceId, runId, run.sessionId, stepId,
                            run.agentProfileId, runUserId, call.name(), operationSummary, call.argumentsJson(),
                            delegationJson));
            long proposalId = proposal.id();
            attributes.put("proposalId", proposalId);
            CompletableFuture<Boolean> decision = confirmationGate.await(
                    runId, stepId, call.name(), call.argumentsJson());
            int markedWaiting = runMapper.updateStatusIf(runId, "WAITING_CONFIRMATION", "RUNNING");
            if (markedWaiting == 0) {
                confirmationGate.decide(runId, stepId, false);
            }
            recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.required", call.name(),
                    "WAITING", Map.of("stepId", stepId, "proposalId", proposalId, "toolName", call.name(),
                            "argumentsHash", proposal.argumentsHash(),
                            "expiresAt", proposal.expiresAt().toString(), "delegation", delegationJson));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("stepId", stepId);
            payload.put("toolName", call.name());
            payload.put("argumentsJson", proposal.argumentsSummary());
            payload.put("authorizationRequired", true);
            payload.put("proposalId", proposalId);
            payload.put("operationSummary", proposal.operationSummary());
            payload.put("argumentsSummary", proposal.argumentsSummary());
            payload.put("argumentsHash", proposal.argumentsHash());
            payload.put("expiresAt", proposal.expiresAt().toString());
            payload.put("delegationJson", delegationJson);
            runEventHub.publish(runId, "confirmation.required", payload);
            boolean approved;
            try {
                approved = decision.get(agentIdentityApi.proposalTimeoutSeconds(workspaceId), TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                approved = false;
            } catch (Exception e) {
                approved = false;
            }
            String currentStatus = runMapper.findById(runId).map(row -> row.status).orElse("");
            if ("CANCELLED".equals(currentStatus)) {
                AgentIdentityApi.ProposalView cancelled = agentIdentityApi.cancelProposal(workspaceId, proposalId);
                attributes.put("approved", false);
                recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.decided", call.name(),
                        cancelled.status(), Map.of("stepId", stepId, "proposalId", proposalId, "approved", false));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "CANCELLED", requestSummary, null, "用户取消", startedAt, Instant.now(), attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "运行已取消", true, List.of());
            }
            if (!approved) {
                AgentIdentityApi.ProposalView after = agentIdentityApi.getProposal(workspaceId, proposalId);
                if (AgentIdentityApi.PROPOSAL_PENDING.equals(after.status())) {
                    after = agentIdentityApi.expireProposal(workspaceId, proposalId);
                }
                attributes.put("approved", false);
                recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.decided", call.name(),
                        after.status(), Map.of("stepId", stepId, "proposalId", proposalId, "approved", false));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "DENIED", requestSummary, deniedJson(), "按次授权未通过：" + after.status(), startedAt,
                        Instant.now(), attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(),
                        "按次授权未通过（" + after.status() + "），已拒绝执行该工具调用", true, List.of());
            }
            String token;
            try {
                token = agentIdentityApi.issueOneTimeToken(workspaceId, proposalId);
            } catch (RuntimeException e) {
                attributes.put("approved", false);
                recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.token.issued", call.name(),
                        "FAILED", Map.of("stepId", stepId, "proposalId", proposalId));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "DENIED", requestSummary, deniedJson(), "一次性授权令牌签发失败", startedAt, Instant.now(),
                        attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "按次授权令牌签发失败：" + Utils.errorMessage(e), true, List.of());
            }
            String tokenPrefix = token.length() >= 12 ? token.substring(0, 12) : token;
            attributes.put("authorizationTokenPrefix", tokenPrefix);
            recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.token.issued", call.name(),
                    "ISSUED", Map.of("stepId", stepId, "proposalId", proposalId, "tokenPrefix", tokenPrefix));
            boolean consumed = agentIdentityApi.consumeToken(workspaceId, proposalId, token);
            recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.token.consumed", call.name(),
                    consumed ? "CONSUMED" : "REJECTED",
                    Map.of("stepId", stepId, "proposalId", proposalId, "tokenPrefix", tokenPrefix));
            if (!consumed) {
                attributes.put("approved", false);
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "DENIED", requestSummary, deniedJson(), "一次性授权令牌校验失败", startedAt, Instant.now(),
                        attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "一次性授权令牌校验失败或已被消费", true, List.of());
            }
            AgentIdentityApi.ProposalView decided = agentIdentityApi.getProposal(workspaceId, proposalId);
            attributes.put("approved", true);
            attributes.put("authorizationDecidedBy", decided.decidedBy() == null ? 0L : decided.decidedBy());
            recordEvent(workspaceId, runId, traceId, spanId, seq, "authorization.decided", call.name(),
                    "APPROVED", Map.of("stepId", stepId, "proposalId", proposalId, "approved", true));
            runMapper.updateStatusIf(runId, "RUNNING", "WAITING_CONFIRMATION");
        } else if (needsConfirmation) {
            int requiredApprovals = dualConfirm ? 2 : 1;
            // 先登记等待项再发布事件/置状态，避免客户端收到 confirmation.required 后立即答复却找不到等待项
            CompletableFuture<Boolean> decision = confirmationGate.await(
                    runId, stepId, call.name(), call.argumentsJson());
            int markedWaiting = runMapper.updateStatusIf(runId, "WAITING_CONFIRMATION", "RUNNING");
            if (markedWaiting == 0) {
                // 运行已取消/结束：立即以拒绝完成等待，不阻塞 10 分钟
                confirmationGate.decide(runId, stepId, false);
            }
            publishConfirmationRequired(workspaceId, runId, traceId, spanId, seq, stepId, call.name(),
                    call.argumentsJson(), 1, requiredApprovals, null);
            boolean approved = awaitConfirmation(decision);
            Long firstApprover = null;
            if (dualConfirm && approved) {
                // 高风险双人确认（ADR-0105）：第二段必须由另一位用户确认（同一用户答复被 ConfirmationGate 拒绝）
                firstApprover = confirmationGate.lastApproverUserId(runId, stepId);
                CompletableFuture<Boolean> second = confirmationGate.await(runId, stepId, 2, call.name(),
                        call.argumentsJson(), firstApprover);
                publishConfirmationRequired(workspaceId, runId, traceId, spanId, seq, stepId, call.name(),
                        call.argumentsJson(), 2, requiredApprovals, firstApprover);
                approved = awaitConfirmation(second);
            }
            String currentStatus = runMapper.findById(runId).map(row -> row.status).orElse("");
            if ("CANCELLED".equals(currentStatus)) {
                attributes.put("approved", false);
                recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.decided",
                        call.name(), "CANCELLED", Map.of("stepId", stepId, "approved", false, "reason", "cancelled"));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "CANCELLED", requestSummary, null, "用户取消", startedAt, Instant.now(), attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "运行已取消", true, List.of());
            }
            if (!approved) {
                attributes.put("approved", false);
                recordSecurityEvent(workspaceId, "TOOL_DENIED", "ASI02", "MEDIUM",
                        "工具调用被拒绝：" + call.name(),
                        Map.of("toolName", call.name(), "taintForcedConfirmation", taintForcedConfirmation),
                        runId, run.sessionId);
                recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.decided",
                        call.name(), "DENIED", Map.of("stepId", stepId, "approved", false));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "DENIED", requestSummary, deniedJson(), "用户拒绝执行", startedAt, Instant.now(), attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "用户拒绝执行该工具调用", true, List.of());
            }
            attributes.put("approved", true);
            if (dualConfirm && firstApprover != null) {
                attributes.put("firstApproverUserId", firstApprover);
            }
            recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.decided",
                    call.name(), "APPROVED", Map.of("stepId", stepId, "approved", true,
                            "approvalsRequired", requiredApprovals));
            runMapper.updateStatusIf(runId, "RUNNING", "WAITING_CONFIRMATION");
        }

        runEventHub.publish(runId, "tool.started", Map.of(
                "stepId", stepId,
                "toolName", call.name(),
                "argumentsJson", call.argumentsJson() == null ? "" : call.argumentsJson()));

        ToolResult result;
        try {
            ToolProvider provider = resolved.registration().provider();
            ToolResult raw = provider.invoke(call.name(), call.argumentsJson(),
                    new ToolInvocationContext(workspaceId, run.sessionId, runId, call.id(), userId(run), null,
                            run.agentProfileId));
            String rawContent = raw.content() == null ? "" : raw.content();
            String guardedContent = rawContent;
            boolean blockedByGuard = false;
            if (!rawContent.isBlank()) {
                GuardrailApi.GuardResult guard = guardrailService.inspectToolOutput(workspaceId, call.name(),
                        rawContent, new GuardrailApi.GuardContext("TOOL", runId, run.sessionId,
                                run.agentProfileId, call.name()));
                if (guard != null && !guard.hits().isEmpty()) {
                    guardrailService.recordHit(workspaceId, "TOOL", guard, runId, run.sessionId);
                    if (guard.blocked()) {
                        blockedByGuard = true;
                        guardedContent = "工具输出触发安全护栏策略：「" + String.join("、", guard.hits())
                                + "」，已拦截";
                    } else {
                        guardedContent = guard.text();
                    }
                }
            }
            if (!blockedByGuard && raw.error() == false) {
                registerDisclosedTools(runIdText, call.name(), rawContent);
            }
            boolean protectedByAgentic = false;
            if (!blockedByGuard && !guardedContent.isBlank()) {
                AgenticSecurityApi.ProtectResult protect = agenticSecurityService.protectUntrusted(
                        workspaceId, runId, run.sessionId, "tool:" + call.name(), guardedContent);
                if (protect != null) {
                    if (protect.text() != null) {
                        guardedContent = protect.text();
                    }
                    protectedByAgentic = protect.protectedByHierarchy();
                }
            }
            if (!blockedByGuard && !protectedByAgentic && guardrailService.untrustedBoundaryEnabled(workspaceId)
                    && !guardedContent.isBlank()) {
                guardedContent = GuardrailService.UNTRUSTED_PREFIX + guardedContent
                        + GuardrailService.UNTRUSTED_SUFFIX;
            }
            List<ArtifactRef> artifacts = blockedByGuard ? List.of() : raw.artifacts();
            if (!blockedByGuard && !raw.error() && !artifacts.isEmpty()) {
                artifacts = artifactCollector.collect(workspaceId, run.sessionId, runId, artifacts);
            }
            result = new ToolResult(call.id(), guardedContent, blockedByGuard || raw.error(), artifacts);
        } catch (RuntimeException e) {
            result = new ToolResult(call.id(),
                    "工具执行失败：" + Utils.errorMessage(e)
                            + "。请检查参数是否符合该工具的 inputSchema（JSON 对象），或确认必填参数后重试。",
                    true, List.of());
        }

        Instant finishedAt = Instant.now();
        String status = result.error() ? "FAILED" : "SUCCESS";
        String errorMessage = result.error() ? result.content() : null;
        emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                status, requestSummary, responseJson(result), errorMessage, startedAt, finishedAt, attributes);
        runEventHub.publish(runId, "tool.finished", Map.of(
                "stepId", stepId,
                "toolName", call.name(),
                "error", result.error()));
        return result;
    }

    /**
     * UI（MCP App / A2UI）发起的工具调用（ADR-0101）：不依附 Run，仍经工具注册表解析、参数校验、确认策略、
     * 输出护栏与不可信边界；无需确认或调用方已获用户确认（userConfirmed）才真正执行。
     */
    @Override
    public UiToolOutcome invokeUiTool(long workspaceId, Long sessionId, Long userId, ToolCall call,
            boolean userConfirmed) {
        if (call == null || call.name() == null || call.name().isBlank()) {
            return new UiToolOutcome(false,
                    new ToolResult(call == null ? null : call.id(), "工具调用无效", true, List.of()));
        }
        var resolvedOpt = toolRegistry.resolve(call.name(), workspaceId);
        if (resolvedOpt.isEmpty()) {
            return new UiToolOutcome(false, new ToolResult(call.id(), "未知工具：" + call.name(), true, List.of()));
        }
        ToolRegistry.Resolved resolved = resolvedOpt.get();
        String argumentError = validateArguments(resolved.descriptor(), call.argumentsJson());
        if (argumentError != null) {
            return new UiToolOutcome(false, new ToolResult(call.id(), argumentError, true, List.of()));
        }
        boolean needsConfirmation = policyRequiresConfirmation(
                workspaceId, resolved.registration().trustLevel(), resolved.descriptor());
        if (needsConfirmation && !userConfirmed) {
            return new UiToolOutcome(true, new ToolResult(call.id(), "", false, List.of()));
        }
        ToolResult result;
        try {
            ToolProvider provider = resolved.registration().provider();
            ToolResult raw = provider.invoke(call.name(), call.argumentsJson(),
                    new ToolInvocationContext(workspaceId, sessionId, 0L, call.id(), userId, null, null));
            String rawContent = raw.content() == null ? "" : raw.content();
            String guardedContent = rawContent;
            boolean blockedByGuard = false;
            if (!rawContent.isBlank()) {
                GuardrailApi.GuardResult guard = guardrailService.inspectToolOutput(workspaceId, call.name(),
                        rawContent, new GuardrailApi.GuardContext("TOOL", 0L, sessionId, null, call.name()));
                if (guard != null && !guard.hits().isEmpty()) {
                    guardrailService.recordHit(workspaceId, "TOOL", guard, 0L, sessionId);
                    if (guard.blocked()) {
                        blockedByGuard = true;
                        guardedContent = "工具输出触发安全护栏策略：「" + String.join("、", guard.hits())
                                + "」，已拦截";
                    } else {
                        guardedContent = guard.text();
                    }
                }
            }
            if (!blockedByGuard && guardrailService.untrustedBoundaryEnabled(workspaceId)
                    && !guardedContent.isBlank()) {
                guardedContent = GuardrailService.UNTRUSTED_PREFIX + guardedContent
                        + GuardrailService.UNTRUSTED_SUFFIX;
            }
            result = new ToolResult(call.id(), guardedContent, blockedByGuard || raw.error(),
                    blockedByGuard ? List.of() : raw.artifacts());
        } catch (RuntimeException e) {
            result = new ToolResult(call.id(), "工具执行失败：" + Utils.errorMessage(e), true, List.of());
        }
        return new UiToolOutcome(false, result);
    }

    /** 工具上下文 userId 取 Run 发起人（ADR-0034），历史 Run 为空回退会话所有者。 */
    @Override
    public List<ToolDescriptor> disclosedTools(String runId, String workspaceId) {
        return disclosureRegistry.descriptors(runId);
    }

    /**
     * 渐进披露（ADR-0035）：tool_search / tool_describe 成功返回的完整 ToolDescriptor 登记进本 Run 已披露集，
     * 后续模型步骤即可直接调用；命名空间索引（无 inputSchemaJson）不登记。
     */
    private void registerDisclosedTools(String runId, String toolName, String content) {
        if (!ToolDiscoveryToolProvider.RESERVED_NAMES.contains(toolName) || content == null || content.isBlank()) {
            return;
        }
        try {
            JsonNode root = Utils.jsonMapper().readTree(content);
            JsonNode array = root == null ? null : root.isArray() ? root : root.path("tools");
            if (array == null || !array.isArray()) {
                return;
            }
            List<ToolDescriptor> tools = new ArrayList<>();
            for (JsonNode node : array) {
                if (node == null || !node.isObject() || !node.hasNonNull("name") || !node.has("inputSchemaJson")) {
                    continue;
                }
                List<String> aliases = new ArrayList<>();
                JsonNode aliasesNode = node.get("aliases");
                if (aliasesNode != null && aliasesNode.isArray()) {
                    for (JsonNode item : aliasesNode) {
                        String alias = item == null || item.isNull() ? "" : item.asText("");
                        if (!alias.isBlank()) {
                            aliases.add(alias.trim());
                        }
                    }
                }
                tools.add(new ToolDescriptor(
                        node.path("name").asText(""),
                        node.path("description").asText(""),
                        node.path("inputSchemaJson").asText(""),
                        node.path("readOnly").asBoolean(false),
                        node.path("destructive").asBoolean(false),
                        node.hasNonNull("origin") ? node.path("origin").asText(null) : null,
                        aliases));
            }
            disclosureRegistry.register(runId, tools);
        } catch (RuntimeException e) {
            // 解析发现结果失败不影响工具调用本身
        }
    }

    /** T1（ADR-0090）：未知工具提示下一步动作与当前已授权集合内的相近工具（不泄露未授权工具名）。 */
    private String unknownToolHint(long workspaceId, List<String> allowedPlugins, String toolName) {
        boolean progressive = false;
        try {
            progressive = settingsApi.getBoolean(workspaceId, "tools.progressive");
        } catch (RuntimeException ignored) {
            // 设置读取失败按关闭处理
        }
        if (progressive) {
            return "。请先调用 tool_search 检索工具名，再用 tool_describe 查看参数；当前 Agent 可用工具见系统提示词【可用工具目录】。";
        }
        List<String> suggestions = new ArrayList<>();
        try {
            suggestions = closestToolNames(toolName, toolRegistry.listDescriptors(workspaceId, allowedPlugins));
        } catch (RuntimeException ignored) {
            // 候选读取失败时不追加建议
        }
        if (suggestions.isEmpty()) {
            return "。请确认工具名是否正确，或向用户说明当前没有可匹配的已授权工具。";
        }
        return "。当前已授权的相近工具：" + String.join("、", suggestions) + "；请确认工具名或改用其中之一。";
    }

    private record ScoredToolName(String name, boolean notContained, int distance) {}

    private static List<String> closestToolNames(String query, List<ToolDescriptor> descriptors) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        List<ScoredToolName> scored = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (ToolDescriptor descriptor : descriptors) {
            if (descriptor == null || descriptor.name() == null || descriptor.name().isBlank()
                    || !seen.add(descriptor.name())) {
                continue;
            }
            String full = descriptor.name().toLowerCase(Locale.ROOT);
            String shortName = shortName(full);
            boolean contains = !needle.isEmpty()
                    && (full.contains(needle) || shortName.contains(needle) || needle.contains(shortName));
            int distance = Math.min(editDistance(needle, shortName), editDistance(needle, full));
            scored.add(new ScoredToolName(descriptor.name(), !contains, distance));
        }
        scored.sort(Comparator.comparing(ScoredToolName::notContained)
                .thenComparingInt(ScoredToolName::distance)
                .thenComparing(ScoredToolName::name));
        List<String> out = new ArrayList<>();
        for (ScoredToolName item : scored) {
            if (out.size() >= 3) {
                break;
            }
            out.add(item.name());
        }
        return out;
    }

    private static String shortName(String name) {
        int index = name == null ? -1 : name.lastIndexOf("__");
        return index >= 0 ? name.substring(index + 2) : (name == null ? "" : name);
    }

    private static int editDistance(String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        if (Math.abs(x.length() - y.length()) > 32) {
            return Math.max(x.length(), y.length());
        }
        int[] previous = new int[y.length() + 1];
        int[] current = new int[y.length() + 1];
        for (int j = 0; j <= y.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= x.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= y.length(); j++) {
                int cost = x.charAt(i - 1) == y.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[y.length()];
    }

    /** T1（ADR-0090）：调用前轻量校验——参数必须是 JSON 对象且顶层 required 字段齐全。 */
    static String validateArguments(ToolDescriptor descriptor, String argumentsJson) {
        String raw = argumentsJson == null || argumentsJson.isBlank() ? "{}" : argumentsJson.trim();
        JsonNode args;
        try {
            args = Utils.jsonMapper().readTree(raw);
        } catch (Exception e) {
            return "工具参数不是合法 JSON 对象：请传入符合该工具 inputSchema 的 JSON 对象（"
                    + Utils.errorMessage(e, 120) + "）";
        }
        if (args == null || !args.isObject()) {
            return "工具参数不是合法 JSON 对象：必须传入 JSON 对象（{...}），请检查参数是否符合该工具的 inputSchema。";
        }
        List<String> required = requiredFields(descriptor == null ? null : descriptor.inputSchemaJson());
        List<String> missing = new ArrayList<>();
        for (String field : required) {
            if (!args.has(field) || args.get(field).isNull()) {
                missing.add(field);
            }
        }
        if (!missing.isEmpty()) {
            return "缺少必填参数：" + String.join("、", missing)
                    + "（该工具必填：" + String.join("、", required) + "）；请补充参数后重试。";
        }
        return null;
    }

    private static List<String> requiredFields(String schemaJson) {
        if (schemaJson == null || schemaJson.isBlank()) {
            return List.of();
        }
        try {
            JsonNode schema = Utils.jsonMapper().readTree(schemaJson);
            JsonNode required = schema == null ? null : schema.get("required");
            if (required == null || !required.isArray()) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (JsonNode item : required) {
                String field = item == null || item.isNull() ? "" : item.asText("");
                if (!field.isBlank()) {
                    out.add(field);
                }
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private Long userId(RunRow run) {
        if (run.initiatorUserId != null) {
            return run.initiatorUserId;
        }
        if (run.sessionId == null) {
            return null;
        }
        try {
            return sessionMapper.findUserIdById(run.sessionId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void emitToolSpan(long workspaceId, long runId, Long sessionId, String traceId,
            String spanId, int seq, String toolName, String status, String requestSummary,
            String responseSummary, String errorMessage, Instant startedAt, Instant finishedAt,
            Map<String, Object> attributes) {
        long durationMs = Math.max(0, Duration.between(startedAt, finishedAt).toMillis());
        traceRecorder.recordSpan(new TraceRecorder.Span(
                workspaceId, runId, sessionId, traceId, spanId, null, seq,
                "TOOL_CALL", toolName, status, null, toolName, null, null,
                startedAt, finishedAt, durationMs, errorMessage, requestSummary, responseSummary,
                Utils.stringifyOrFallback(attributes, "{}")));
    }

    private void recordEvent(long workspaceId, long runId, String traceId, String spanId, int seq,
            String type, String name, String status, Map<String, Object> payload) {
        traceRecorder.recordEvent(new TraceRecorder.Event(
                java.util.UUID.randomUUID().toString(), workspaceId, runId, traceId, spanId, seq,
                type, name, status, Utils.stringifyOrFallback(payload, "{}"), Instant.now()));
    }

    private record ConfirmationDecision(boolean confirmRequired, boolean dualConfirm, String autonomyLevel) {}

    /** 治理中心自主等级（ADR-0105）：有治理档案时按自主等级矩阵判定，否则沿用工作区 POLICY 槽位。 */
    private ConfirmationDecision resolveConfirmation(long workspaceId, RunRow run, ToolRegistry.Resolved resolved) {
        if (run.agentProfileId != null && agentGovernanceApi != null) {
            AgentGovernanceApi.AutonomyDecision autonomy = agentGovernanceApi.policyFor(workspaceId, run.agentProfileId,
                    resolved.descriptor() != null && resolved.descriptor().readOnly(),
                    resolved.descriptor() != null && resolved.descriptor().destructive(),
                    resolved.registration().trustLevel() == TrustLevel.COMMUNITY);
            if (autonomy != null && autonomy.governed()) {
                return new ConfirmationDecision(autonomy.confirmRequired(), autonomy.dualConfirm(),
                        autonomy.autonomyLevel());
            }
        }
        return new ConfirmationDecision(
                policyRequiresConfirmation(workspaceId, resolved.registration().trustLevel(), resolved.descriptor()),
                false, null);
    }

    private static boolean awaitConfirmation(CompletableFuture<Boolean> decision) {
        try {
            return decision.get(10, TimeUnit.MINUTES);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private void publishConfirmationRequired(long workspaceId, long runId, String traceId, String spanId, int seq,
            long stepId, String toolName, String argumentsJson, int stage, int requiredApprovals,
            Long firstApproverUserId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepId", stepId);
        payload.put("toolName", toolName);
        payload.put("stage", stage);
        payload.put("requiredApprovals", requiredApprovals);
        if (firstApproverUserId != null) {
            payload.put("firstApproverUserId", firstApproverUserId);
        }
        recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.required", toolName, "WAITING", payload);
        Map<String, Object> event = new LinkedHashMap<>(payload);
        event.put("argumentsJson", argumentsJson == null ? "" : argumentsJson);
        runEventHub.publish(runId, "confirmation.required", event);
    }

    private boolean policyRequiresConfirmation(long workspaceId, TrustLevel trustLevel,
            io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor descriptor) {
        try {
            return slotRegistry.get(SlotType.POLICY, PolicyProvider.class, workspaceId)
                    .requiresConfirmation(trustLevel, descriptor);
        } catch (RuntimeException e) {
            return !(trustLevel != null && trustLevel != TrustLevel.COMMUNITY
                    && descriptor != null && descriptor.readOnly());
        }
    }

    private static String requestJson(String argumentsJson) {
        try {
            if (argumentsJson != null && !argumentsJson.isBlank()) {
                JsonNode args = Utils.jsonMapper().readTree(argumentsJson);
                return Utils.stringify(Map.of("arguments", args));
            }
        } catch (Exception ignored) {
            // 非 JSON 参数按原文保留
        }
        return rawJson(argumentsJson);
    }

    private static String rawJson(String value) {
        return Utils.stringifyOrFallback(Map.of("argumentsRaw", value == null ? "" : value), "{}");
    }

    private static String responseJson(ToolResult result) {
        return Utils.stringifyOrFallback(Map.of(
                "content", result.content() == null ? "" : result.content(),
                "error", result.error(),
                "artifacts", result.artifacts()), "{}");
    }

    private static String deniedJson() {
        return "{\"denied\":true}";
    }

    private void recordSecurityEvent(long workspaceId, String eventType, String asi, String severity,
            String title, Map<String, Object> detail, Long runId, Long sessionId) {
        try {
            agenticSecurityService.recordEvent(workspaceId, new AgenticSecurityApi.EventInput(
                    eventType, asi, severity, title, Utils.stringifyOrFallback(detail, "{}"),
                    runId, sessionId, null));
        } catch (RuntimeException ignored) {
            // 安全事件 best-effort，不影响工具调用
        }
    }
}
