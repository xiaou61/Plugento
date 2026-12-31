package io.github.xiaou61.plugento.kernel.api.a2a;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A2A v1.0 双向互操作端口（可选模块 plugento-a2a，运行时开关 features.a2a，ADR-0099）：
 * 出站 Agent Card 与 HTTP+JSON 协议操作（Task 映射 Run/工作流运行，Artifact 映射产物与最终回答），
 * 入站远程 A2A Agent 登记管理。协议 JSON 以 Map/List 形态返回，由 Web 层透传。
 */
public interface A2aApi {

    String PROTOCOL_VERSION = "1.0";
    String BINDING_HTTP_JSON = "HTTP+JSON";

    record SkillView(String id, String name, String description, List<String> tags, List<String> examples) {
        public SkillView {
            tags = tags == null ? List.of() : List.copyOf(tags);
            examples = examples == null ? List.of() : List.copyOf(examples);
        }
    }

    record RemoteAgentView(long id, String name, String description, String agentCardUrl, String endpointUrl,
            String protocolBinding, String protocolVersion, String tenant, String trustLevel, String authType,
            String authHeaderName, boolean hasCredential, boolean enabled, boolean cardSigned,
            boolean signatureVerified, List<SkillView> skills, String lastError, Instant lastCheckedAt,
            Instant createdAt, Instant updatedAt) {
        public RemoteAgentView {
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
    }

    /** 登记/修改远程 A2A Agent；authToken 留空表示保持原凭据，authType=NONE 清除凭据。 */
    record RemoteAgentInput(String name, String agentCardUrl, String trustLevel, String authType,
            String authToken, String authHeaderName, Boolean enabled) {}

    /** 出站暴露的 A2A 目标（AgentProfile 或工作流）。 */
    record ExposedTargetView(String targetKey, String targetType, long targetId, String name, String description,
            boolean isDefault, String agentCardPath) {}

    record TaskSummaryView(String taskId, String contextId, String targetKey, String targetType, long targetId,
            String state, String errorMessage, Long runId, Long workflowRunId, Long sessionId, long createdBy,
            Instant createdAt, Instant updatedAt) {}

    // ---------- Agent Card（公开发现） ----------

    /** 默认目标的 Agent Card；无可用目标时抛 NotFound。 */
    Map<String, Object> defaultAgentCard(long workspaceId, String baseUrl);

    /** 指定目标（agent-{id} / workflow-{id}）的 Agent Card。 */
    Map<String, Object> agentCard(long workspaceId, String targetKey, String baseUrl);

    /** Agent Card 签名公钥（JWKS）；未配置签名私钥时 keys 为空数组。 */
    Map<String, Object> jwks();

    List<ExposedTargetView> listExposedTargets(long workspaceId);

    // ---------- 协议操作（HTTP+JSON） ----------

    /** 校验 A2A-Version：仅支持 1.0；缺失/空按 0.3 不支持处理（400 VERSION_NOT_SUPPORTED）。 */
    void requireSupportedVersion(String version);

    /**
     * SendMessage：新建任务，或按 message.taskId 延续已有任务；waitMillis<=0 立即返回，
     * 否则最多阻塞 waitMillis 直至终态/中断态。返回 {"task": Task}。
     */
    Map<String, Object> sendMessage(long workspaceId, long userId, String userRole, Map<String, Object> request,
            long waitMillis, String baseUrl);

    /** GetTask：返回 Task 对象（historyLength 为空返回默认上限，0 不含历史）。 */
    Map<String, Object> getTask(long workspaceId, long userId, String taskId, Integer historyLength, String baseUrl);

    /** ListTasks：params 为 camelCase 查询参数（contextId/status/pageSize/pageToken/historyLength/statusTimestampAfter/includeArtifacts）。 */
    Map<String, Object> listTasks(long workspaceId, long userId, Map<String, String> params, String baseUrl);

    /** CancelTask：取消未终态任务并返回更新后的 Task；终态任务 400 TASK_NOT_CANCELABLE。 */
    Map<String, Object> cancelTask(long workspaceId, long userId, String taskId, String baseUrl);

    /** SubscribeToTask 前置校验：任务存在且非终态，返回当前 Task（流首事件）。 */
    Map<String, Object> prepareTaskSubscription(long workspaceId, long userId, String taskId, String baseUrl);

    /**
     * 顺序回调 StreamResponse 事件（statusUpdate / artifactUpdate / 终态 statusUpdate 与最终 Task 快照），
     * 阻塞直到任务进入终态/中断态或 cancelled 返回 true。
     */
    void streamTaskUpdates(long workspaceId, long userId, String taskId, String baseUrl,
            Consumer<Map<String, Object>> onEvent, BooleanSupplier cancelled);

    // ---------- 管理端 ----------

    PageResult<RemoteAgentView> listRemoteAgents(long workspaceId, PageQuery query);

    RemoteAgentView createRemoteAgent(long workspaceId, long actorId, RemoteAgentInput input);

    RemoteAgentView updateRemoteAgent(long workspaceId, long id, RemoteAgentInput input);

    void deleteRemoteAgent(long workspaceId, long id);

    /** 重新拉取并校验远程 Agent Card，更新技能/端点/签名状态与 lastError。 */
    RemoteAgentView refreshRemoteAgent(long workspaceId, long id);

    PageResult<TaskSummaryView> listAllTasks(long workspaceId, PageQuery query);
}
