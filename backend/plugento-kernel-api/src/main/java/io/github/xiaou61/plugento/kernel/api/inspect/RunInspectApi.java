package io.github.xiaou61.plugento.kernel.api.inspect;

import java.time.Instant;
import java.util.List;

/**
 * 运行异常巡检只读端口（ADR-0089）：供可选模块 plugento-observability 读取业务库中的
 * 已完成 Run、会话事件、用户消息与模型用量，不反向依赖内核实现。
 */
public interface RunInspectApi {

    record FinishedRun(long id, long workspaceId, long sessionId, Long agentProfileId,
            String status, Integer promptTokens, Integer completionTokens,
            Instant startedAt, Instant finishedAt) {}

    record EventRow(String type, String payloadJson, Instant createdAt) {}

    record RunUsage(String model, long promptTokens, long completionTokens) {}

    /** 按完成时间窗口与 id 游标取 FINISHED 状态的 Run；workspaceId 为 null 时跨工作区。 */
    List<FinishedRun> listFinished(Long workspaceId, String status, Instant since, Instant until,
            long afterId, int limit);

    /** 同窗口按 id 倒序取最新 Run（beforeId 为上一页最小 id，首页传 Long.MAX_VALUE），供在线抽样优先覆盖最新生产流量（ADR-0106）。 */
    List<FinishedRun> listFinishedDesc(Long workspaceId, String status, Instant since, Instant until,
            long beforeId, int limit);

    /** 该 Run 的触发用户消息全文；重新生成生成的无 USER_MESSAGE 事件回退会话最近一条用户消息。 */
    String userMessageOfRun(long runId, long sessionId);

    /** 该 Run 的 session_events，按 id 升序。 */
    List<EventRow> eventsOfRun(long runId);

    /** 成本漂移基线：同工作区 + 同 Agent 近 N 天 COMPLETED Run 的 prompt_tokens（封顶 limit 条）。 */
    List<Integer> promptTokenBaseline(long workspaceId, Long agentProfileId, Instant since, int limit);

    /** 该 Run 每次模型调用的模型与用量。 */
    List<RunUsage> usageOfRun(long runId);
}
