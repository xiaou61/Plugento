package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** MCP App 通过 updateModelContext 上报的界面上下文（mcp_ui_contexts，ADR-0101；按 widget 覆盖保存，不可信内容）。 */
public class McpUiContextRow {
    public Long id;
    public Long widgetId;
    public Long sessionId;
    public Long workspaceId;
    public String serverRef;
    public String resourceUri;
    public String contextJson;
    public Instant createdAt;
    public Instant updatedAt;
}
