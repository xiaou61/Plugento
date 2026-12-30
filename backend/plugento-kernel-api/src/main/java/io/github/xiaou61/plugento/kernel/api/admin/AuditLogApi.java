package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/** 操作日志端口：统一记录登录与所有写操作，供管理端分页查询。 */
public interface AuditLogApi {

    record AuditLogEntry(
            long workspaceId,
            Long actorId,
            String actorUsername,
            String actorDisplayName,
            String actorRole,
            String action,
            String description,
            String httpMethod,
            String path,
            String targetType,
            String targetId,
            Integer statusCode,
            boolean success,
            String errorMessage,
            String requestJson,
            String changesJson,
            String ip,
            String userAgent) {}

    record AuditLogView(
            long id,
            Long actorId,
            String actorUsername,
            String actorDisplayName,
            String actorRole,
            String action,
            String description,
            String httpMethod,
            String path,
            String targetType,
            String targetId,
            Integer statusCode,
            boolean success,
            String errorMessage,
            String requestJson,
            String changesJson,
            String ip,
            String userAgent,
            Instant createdAt) {}

    /** 导出筛选：时间为左闭右开 [from, to)，均可空；limit 默认 1000、最大 5000（服务端夹取）。 */
    record AuditLogFilter(String keyword, String action, Boolean success, Instant from, Instant to, String actor,
            String targetType, String targetId, Integer limit) {}

    void record(AuditLogEntry entry);

    PageResult<AuditLogView> list(long workspaceId, String keyword, String action, Boolean success, PageQuery query);

    /** 合规导出：按筛选条件返回至多 limit 条审计记录（id 倒序）；数据已由写入侧脱敏截断。 */
    List<AuditLogView> export(long workspaceId, AuditLogFilter filter);

    /** 与某次 Run 关联的操作审计（run.start / run.confirm / run.cancel 等）。 */
    List<AuditLogView> listForRun(long workspaceId, long sessionId, long runId);
}
