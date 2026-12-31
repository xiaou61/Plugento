package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.chat.AccessDeniedException;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.chat.SessionRole;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetMapper;
import io.github.xiaou61.plugento.kernel.persistence.HtmlWidgetRow;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 交互式沙箱 HTML / MCP App / A2UI 产物读取（Viewer+ 可按会话读取；渲染在独立沙箱 iframe 中进行）。
 * MCP App 产物额外校验对应 ui:// 资源未被管理员禁用（ADR-0101）。
 */
@Service
public class WidgetService implements WidgetApi {

    private final HtmlWidgetMapper widgetMapper;
    private final McpUiResourceMapper resourceMapper;
    private final SessionAccess sessionAccess;

    public WidgetService(HtmlWidgetMapper widgetMapper, McpUiResourceMapper resourceMapper,
            SessionAccess sessionAccess) {
        this.widgetMapper = widgetMapper;
        this.resourceMapper = resourceMapper;
        this.sessionAccess = sessionAccess;
    }

    @Override
    public List<HtmlWidgetView> listBySession(long workspaceId, long userId, long sessionId) {
        SessionRow session = sessionAccess.require(workspaceId, userId, sessionId, SessionRole.VIEWER).session();
        return widgetMapper.listBySession(session.id).stream().map(this::toView).toList();
    }

    @Override
    public HtmlWidgetContent getContent(long workspaceId, long userId, long widgetId) {
        HtmlWidgetRow row = requireAccessible(workspaceId, userId, widgetId);
        return new HtmlWidgetContent(row.id, row.sessionId, row.runId, row.name,
                row.version == null ? 1 : row.version, row.html == null ? "" : row.html,
                kindOf(row), row.sourceRef, row.sourceUri);
    }

    @Override
    public WidgetDefinition getDefinition(long workspaceId, long userId, long widgetId) {
        HtmlWidgetRow row = requireAccessible(workspaceId, userId, widgetId);
        Map<String, Object> payload = new LinkedHashMap<>();
        if (row.payloadJson != null && !row.payloadJson.isBlank()) {
            try {
                Object parsed = Utils.jsonMapper().readValue(row.payloadJson, Object.class);
                if (parsed instanceof Map<?, ?> map) {
                    for (Map.Entry<?, ?> entry : map.entrySet()) {
                        payload.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                }
            } catch (RuntimeException ignored) {
                // 损坏的 payload 按空对象处理，前端展示空态
            }
        }
        return new WidgetDefinition(row.id, row.sessionId, row.runId, row.name,
                row.version == null ? 1 : row.version, kindOf(row), row.sourceRef, row.sourceUri, payload);
    }

    private HtmlWidgetRow requireAccessible(long workspaceId, long userId, long widgetId) {
        HtmlWidgetRow row = widgetMapper.findById(widgetId)
                .orElseThrow(() -> new NotFoundException("HTML 产物不存在"));
        sessionAccess.require(workspaceId, userId, row.sessionId, SessionRole.VIEWER);
        if (KIND_MCP_APP.equals(kindOf(row)) && row.sourceRef != null && row.sourceUri != null) {
            McpUiResourceRow resource = resourceMapper.findByRefAndUri(row.sourceRef, row.sourceUri).orElse(null);
            if (resource != null && !Boolean.TRUE.equals(resource.enabled)) {
                throw new AccessDeniedException("该 MCP App UI 资源已被管理员禁用");
            }
        }
        return row;
    }

    private static String kindOf(HtmlWidgetRow row) {
        return row.kind == null || row.kind.isBlank() ? KIND_HTML : row.kind;
    }

    private HtmlWidgetView toView(HtmlWidgetRow row) {
        return new HtmlWidgetView(row.id, row.sessionId, row.runId, row.name,
                row.version == null ? 1 : row.version, row.createdAt, kindOf(row), row.sourceRef, row.sourceUri);
    }
}
