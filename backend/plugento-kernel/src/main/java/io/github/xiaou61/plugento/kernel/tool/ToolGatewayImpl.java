package io.github.xiaou61.plugento.kernel.tool;

import io.github.xiaou61.plugento.common.util.Errors;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.common.util.Numbers;
import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.policy.PolicyProvider;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.api.trace.TraceRecorder;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.application.ArtifactCollector;
import io.github.xiaou61.plugento.kernel.application.AgentProfileService;
import io.github.xiaou61.plugento.kernel.event.RunEventHub;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.api.trace.TraceIds;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 工具网关：所有工具调用都必须经过这里——策略判定、人工确认、事件推送、产出收集；
 * 轨迹通过 TraceRecorder 异步入队，不在热路径同步写步骤表。
 */
@Service
public class ToolGatewayImpl implements ToolGateway {

    private static final Logger log = LoggerFactory.getLogger(ToolGatewayImpl.class);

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

    public ToolGatewayImpl(ToolRegistry toolRegistry,
            RunMapper runMapper,
            RunEventHub runEventHub,
            ConfirmationGate confirmationGate,
            ArtifactCollector artifactCollector,
            SlotRegistry slotRegistry,
            TraceRecorder traceRecorder,
            AgentProfileMapper agentProfileMapper,
            SessionMapper sessionMapper,
            ToolDisclosureRegistry disclosureRegistry) {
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
    }

    @Override
    public ToolResult invoke(String runIdText, String workspaceIdText, ToolCall call) {
        Long runIdValue = Numbers.parseLongOrNull(runIdText);
        Long workspaceIdValue = Numbers.parseLongOrNull(workspaceIdText);
        if (runIdValue == null || workspaceIdValue == null) {
            return new ToolResult(call.id(), "工具调用上下文无效", true, List.of());
        }
        long runId = runIdValue;
        long workspaceId = workspaceIdValue;
        RunRow run = runMapper.findById(runId).orElse(null);
        if (run == null) {
            return new ToolResult(call.id(), "Run 不存在", true, List.of());
        }
        var resolvedOpt = toolRegistry.resolve(call.name(), workspaceId);
        if (resolvedOpt.isEmpty()) {
            log.warn("工具调用被拒绝：未知工具 {}（workspace={}, run={}）", call.name(), workspaceId, runId);
            return new ToolResult(call.id(), "未知工具：" + call.name(), true, List.of());
        }
        ToolRegistry.Resolved resolved = resolvedOpt.get();
        if (run.agentProfileId != null) {
            var agentProfile = agentProfileMapper.findById(run.agentProfileId, workspaceId).orElse(null);
            boolean allowed = !toolRegistry.requiresPluginGrant(resolved.registration())
                    || AgentProfileService.pluginAllowed(agentProfile, resolved.registration().extensionId());
            if (!allowed) {
                log.warn("工具调用被拒绝：Agent 未授权插件 {}（tool={}, run={}）",
                        resolved.registration().extensionId(), call.name(), runId);
                return new ToolResult(call.id(),
                        "当前 Agent 未授权调用该插件工具（TOOL_NOT_ALLOWED）：" + call.name(), true, List.of());
            }
        }
        boolean needsConfirmation = policyRequiresConfirmation(
                workspaceId, resolved.registration().trustLevel(), resolved.descriptor());
        if (!needsConfirmation && (resolved.registration().trustLevel() == null
                || resolved.registration().trustLevel() == TrustLevel.COMMUNITY
                || resolved.descriptor() == null
                || !resolved.descriptor().readOnly())) {
            log.warn("工具未按策略要求确认：tool={} trust={} readOnly={} extension={}",
                    call.name(), resolved.registration().trustLevel(),
                    resolved.descriptor() == null ? null : resolved.descriptor().readOnly(),
                    resolved.registration().extensionId());
        }

        Instant startedAt = Instant.now();
        int seq = traceRecorder.nextSeq(runId);
        long stepId = seq;
        String traceId = TraceIds.traceId(runId);
        String spanId = traceRecorder.newSpanId();
        String requestSummary = requestJson(call.argumentsJson());
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("trustLevel", String.valueOf(resolved.registration().trustLevel()));
        attributes.put("needsConfirmation", needsConfirmation);

        if (needsConfirmation) {
            // 先登记等待项再发布事件/置状态，避免客户端收到 confirmation.required 后立即答复却找不到等待项
            CompletableFuture<Boolean> decision = confirmationGate.await(
                    runId, stepId, call.name(), call.argumentsJson());
            int markedWaiting = runMapper.updateStatusIf(runId, "WAITING_CONFIRMATION", "RUNNING");
            if (markedWaiting == 0) {
                // 运行已取消/结束：立即以拒绝完成等待，不阻塞 10 分钟
                confirmationGate.decide(runId, stepId, false);
            }
            recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.required",
                    call.name(), "WAITING", Map.of("stepId", stepId, "toolName", call.name()));
            runEventHub.publish(runId, "confirmation.required", Map.of(
                    "stepId", stepId,
                    "toolName", call.name(),
                    "argumentsJson", call.argumentsJson() == null ? "" : call.argumentsJson()));
            boolean approved;
            try {
                approved = decision.get(10, TimeUnit.MINUTES);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                approved = false;
            } catch (Exception e) {
                approved = false;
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
                recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.decided",
                        call.name(), "DENIED", Map.of("stepId", stepId, "approved", false));
                emitToolSpan(workspaceId, runId, run.sessionId, traceId, spanId, seq, call.name(),
                        "DENIED", requestSummary, deniedJson(), "用户拒绝执行", startedAt, Instant.now(), attributes);
                runEventHub.publish(runId, "tool.finished",
                        Map.of("stepId", stepId, "toolName", call.name(), "error", true));
                return new ToolResult(call.id(), "用户拒绝执行该工具调用", true, List.of());
            }
            attributes.put("approved", true);
            recordEvent(workspaceId, runId, traceId, spanId, seq, "confirmation.decided",
                    call.name(), "APPROVED", Map.of("stepId", stepId, "approved", true));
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
            List<ArtifactRef> artifacts = raw.artifacts();
            if (!raw.error() && !artifacts.isEmpty()) {
                artifacts = artifactCollector.collect(workspaceId, run.sessionId, runId, artifacts);
            }
            result = new ToolResult(call.id(), raw.content(), raw.error(), artifacts);
            if (!result.error()) {
                registerDisclosedTools(runIdText, call.name(), result.content());
            }
        } catch (RuntimeException e) {
            result = new ToolResult(call.id(), "工具执行失败：" + Errors.message(e), true, List.of());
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
            JsonNode root = Json.mapper().readTree(content);
            JsonNode array = root == null ? null : root.isArray() ? root : root.path("tools");
            if (array == null || !array.isArray()) {
                return;
            }
            List<ToolDescriptor> tools = new ArrayList<>();
            for (JsonNode node : array) {
                if (node == null || !node.isObject() || !node.hasNonNull("name") || !node.has("inputSchemaJson")) {
                    continue;
                }
                tools.add(new ToolDescriptor(
                        node.path("name").asText(""),
                        node.path("description").asText(""),
                        node.path("inputSchemaJson").asText(""),
                        node.path("readOnly").asBoolean(false),
                        node.path("destructive").asBoolean(false),
                        node.hasNonNull("origin") ? node.path("origin").asText(null) : null));
            }
            disclosureRegistry.register(runId, tools);
        } catch (RuntimeException e) {
            // 解析发现结果失败不影响工具调用本身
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
                Json.stringifyOrFallback(attributes, "{}")));
    }

    private void recordEvent(long workspaceId, long runId, String traceId, String spanId, int seq,
            String type, String name, String status, Map<String, Object> payload) {
        traceRecorder.recordEvent(new TraceRecorder.Event(
                java.util.UUID.randomUUID().toString(), workspaceId, runId, traceId, spanId, seq,
                type, name, status, Json.stringifyOrFallback(payload, "{}"), Instant.now()));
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
                JsonNode args = Json.mapper().readTree(argumentsJson);
                return Json.stringify(Map.of("arguments", args));
            }
        } catch (Exception ignored) {
            // 非 JSON 参数按原文保留
        }
        return rawJson(argumentsJson);
    }

    private static String rawJson(String value) {
        return Json.stringifyOrFallback(Map.of("argumentsRaw", value == null ? "" : value), "{}");
    }

    private static String responseJson(ToolResult result) {
        return Json.stringifyOrFallback(Map.of(
                "content", result.content() == null ? "" : result.content(),
                "error", result.error(),
                "artifacts", result.artifacts()), "{}");
    }

    private static String deniedJson() {
        return "{\"denied\":true}";
    }
}
