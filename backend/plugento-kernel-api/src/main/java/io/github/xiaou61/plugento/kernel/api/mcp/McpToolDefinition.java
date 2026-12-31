package io.github.xiaou61.plugento.kernel.api.mcp;

/**
 * 归一化后的 MCP 工具描述；{@code uiResourceUri} 来自工具 {@code _meta.ui.resourceUri}（MCP Apps 扩展，ADR-0101），
 * 非空表示该工具带有交互界面资源（ui://...）。
 */
public record McpToolDefinition(
        String name,
        String description,
        String inputSchemaJson,
        boolean readOnly,
        boolean destructive,
        String uiResourceUri) {

    public McpToolDefinition(String name, String description, String inputSchemaJson, boolean readOnly,
            boolean destructive) {
        this(name, description, inputSchemaJson, readOnly, destructive, null);
    }

    public McpToolDefinition {
        uiResourceUri = uiResourceUri == null || uiResourceUri.isBlank() ? null : uiResourceUri.trim();
    }
}
