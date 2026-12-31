package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.mcp.McpAppApi;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端 MCP Apps UI 资源审查（ADR-0101）：列出已缓存的 ui:// 资源、预览 HTML 内容、
 * 刷新某个 Server 的 UI 资源（发现并拉取），以及启用/禁用（禁用后工作台不再渲染、UI 工具调用被拒绝）。
 */
@RestController
@RequestMapping("/api/v1/admin/mcp-apps")
public class McpAppAdminController {

    public record RefreshRequest(String serverRef) {}

    public record ResourceUpdateRequest(Boolean enabled) {}

    private final McpAppApi mcpAppApi;

    public McpAppAdminController(McpAppApi mcpAppApi) {
        this.mcpAppApi = mcpAppApi;
    }

    @GetMapping("/resources")
    public PageResult<McpAppApi.UiResourceView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return mcpAppApi.listUiResources(PageQuery.of(page, size));
    }

    @GetMapping("/resources/{id}")
    public McpAppApi.UiResourceContent get(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return mcpAppApi.getUiResourceContent(id);
    }

    @AuditAction(action = "mcp-app.resource.refresh", description = "刷新 MCP App UI 资源", targetType = "mcp-app")
    @PostMapping("/resources/refresh")
    public McpAppApi.RefreshResult refresh(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) RefreshRequest request) {
        if (request == null || request.serverRef() == null || request.serverRef().isBlank()) {
            throw new IllegalArgumentException("缺少 serverRef");
        }
        return mcpAppApi.refreshUiResources(request.serverRef(), user.workspaceId(), user.userId());
    }

    @AuditAction(action = "mcp-app.resource.update", description = "启用/禁用 MCP App UI 资源", targetType = "mcp-app")
    @PutMapping("/resources/{id}")
    public McpAppApi.UiResourceView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) ResourceUpdateRequest request) {
        if (request == null || request.enabled() == null) {
            throw new IllegalArgumentException("缺少 enabled");
        }
        return mcpAppApi.setUiResourceEnabled(id, request.enabled(), user.userId());
    }
}
