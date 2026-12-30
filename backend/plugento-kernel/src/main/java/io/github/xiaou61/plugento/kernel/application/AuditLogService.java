package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.persistence.AuditLogMapper;
import io.github.xiaou61.plugento.kernel.persistence.AuditLogRow;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class AuditLogService implements AuditLogApi {

    private static final int DEFAULT_EXPORT_LIMIT = 1000;
    private static final int MAX_EXPORT_LIMIT = 5000;

    private final AuditLogMapper mapper;

    public AuditLogService(AuditLogMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void record(AuditLogEntry entry) {
        // workspaceId = 0 表示全局认证事件（如登录失败），管理端查询时会一并返回
        if (entry == null || entry.workspaceId() < 0 || isBlank(entry.action())) {
            return;
        }
        AuditLogRow row = new AuditLogRow();
        row.workspaceId = entry.workspaceId();
        row.actorId = entry.actorId();
        row.actorUsername = entry.actorUsername();
        row.actorDisplayName = entry.actorDisplayName();
        row.actorRole = entry.actorRole();
        row.action = entry.action();
        row.description = entry.description();
        row.httpMethod = entry.httpMethod();
        row.path = entry.path();
        row.requestJson = entry.requestJson();
        row.changesJson = entry.changesJson();
        row.targetType = entry.targetType();
        row.targetId = entry.targetId();
        row.statusCode = entry.statusCode();
        row.success = entry.success();
        row.errorMessage = entry.errorMessage();
        row.ip = entry.ip();
        row.userAgent = entry.userAgent();
        row.createdAt = Instant.now();
        mapper.insert(row);
    }

    @Override
    public PageResult<AuditLogView> list(long workspaceId, String keyword, String action,
            Boolean success, PageQuery query) {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.trim();
        String act = action == null || action.isBlank() ? null : action.trim();
        long total = mapper.countPage(workspaceId, kw, act, success);
        if (total == 0) {
            return PageResult.of(List.of(), 0, query);
        }
        List<AuditLogView> items = mapper.listPage(workspaceId, kw, act, success,
                        query.size(), query.offset()).stream()
                .map(AuditLogService::toView)
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public List<AuditLogView> export(long workspaceId, AuditLogFilter filter) {
        AuditLogFilter f = filter == null ? new AuditLogFilter(null, null, null, null, null, null, null, null, null)
                : filter;
        if (f.from() != null && f.to() != null && !f.from().isBefore(f.to())) {
            throw new IllegalArgumentException("开始时间必须早于结束时间");
        }
        int limit = f.limit() == null ? DEFAULT_EXPORT_LIMIT : f.limit();
        if (limit <= 0) {
            throw new IllegalArgumentException("limit 必须大于 0（最大 " + MAX_EXPORT_LIMIT + "）");
        }
        limit = Math.min(limit, MAX_EXPORT_LIMIT);
        return mapper.listForExport(workspaceId,
                        clean(f.keyword(), "keyword"), clean(f.action(), "action"), f.success(), f.from(), f.to(),
                        clean(f.actor(), "actor"), clean(f.targetType(), "targetType"),
                        clean(f.targetId(), "targetId"), limit).stream()
                .map(AuditLogService::toView)
                .toList();
    }

    private static String clean(String value, String field) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        if (text.length() > 200) {
            throw new IllegalArgumentException(field + " 不能超过 200 字符");
        }
        return text;
    }

    @Override
    public List<AuditLogView> listForRun(long workspaceId, long sessionId, long runId) {
        return mapper.listForRun(workspaceId, sessionId, runId).stream()
                .map(AuditLogService::toView)
                .toList();
    }

    private static AuditLogView toView(AuditLogRow row) {
        return new AuditLogView(
                row.id == null ? 0 : row.id,
                row.actorId,
                row.actorUsername,
                row.actorDisplayName,
                row.actorRole,
                row.action,
                row.description,
                row.httpMethod,
                row.path,
                row.targetType,
                row.targetId,
                row.statusCode,
                Boolean.TRUE.equals(row.success),
                row.errorMessage,
                row.requestJson,
                row.changesJson,
                row.ip,
                row.userAgent,
                row.createdAt);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
