package io.github.xiaou61.plugento.kernel.api.mcp;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/**
 * MCP Apps 交互界面端口（ADR-0101）：管理端审查/禁用某个 Server 的 ui:// 资源（资源 HTML 按不可信内容处理），
 * 工作台 MCP App iframe 通过 JSON-RPC 桥回传的模型上下文与 UI 发起的工具调用（经 ToolGateway 确认/护栏/审计）。
 */
public interface McpAppApi {

    /** 已缓存的 UI 资源（管理端审查视图）。 */
    record UiResourceView(long id, String serverRef, String resourceUri, String name, String mimeType,
            long sizeBytes, String sha256, boolean enabled, Instant fetchedAt, Instant updatedAt) {}

    record UiResourceContent(UiResourceView resource, String html) {}

    /** 刷新某个 Server 的 UI 资源：读取工具 _meta.ui.resourceUri 声明的 ui:// 资源并缓存。 */
    record RefreshResult(String serverRef, int discovered, int fetched, List<String> errors,
            List<UiResourceView> items) {}

    /** MCP App UI 可调用的同 Server 工具。 */
    record UiToolView(String name, String description, String inputSchemaJson, boolean readOnly,
            boolean destructive, String uiResourceUri) {}

    /**
     * UI 发起工具调用的结果：status=OK 时带 toolresult；status=CONFIRMATION_REQUIRED 时需用户明确确认后带
     * confirmed=true 重放（服务端按 ToolGateway 策略判定）。
     */
    record UiToolCallResult(String status, String toolName, String argumentsJson, String content,
            boolean isError, String structuredContentJson) {}

    PageResult<UiResourceView> listUiResources(PageQuery query);

    UiResourceContent getUiResourceContent(long id);

    UiResourceView setUiResourceEnabled(long id, boolean enabled, long actorId);

    RefreshResult refreshUiResources(String serverRef, long workspaceId, long actorId);

    List<UiToolView> listWidgetTools(long workspaceId, long userId, long widgetId);

    UiToolCallResult callWidgetTool(long workspaceId, long userId, long widgetId, String toolName,
            String argumentsJson, boolean confirmed);

    /** 接收 UI 的 updateModelContext：按 widget 覆盖保存（不可信内容，有长度上限），后续 Run 经 ContextAugmenter 注入。 */
    void updateWidgetContext(long workspaceId, long userId, long widgetId, String contentJson,
            String structuredContentJson);
}
