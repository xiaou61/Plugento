package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** MCP Server 的 ui:// 交互界面资源缓存与审查状态（mcp_ui_resources，ADR-0101）。 */
public class McpUiResourceRow {
    public Long id;
    public String serverRef;
    public String resourceUri;
    public String name;
    public String mimeType;
    public String html;
    public String sha256;
    public Long sizeBytes;
    public Boolean enabled;
    public Instant fetchedAt;
    public Instant updatedAt;
}
