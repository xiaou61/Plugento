package io.github.xiaou61.plugento.kernel.api.mcp;

/** MCP resources/read 返回的单个文本资源内容（MCP Apps 的 ui:// 资源 HTML，ADR-0101）。 */
public record McpResourceContent(String uri, String mimeType, String text) {

    public McpResourceContent {
        uri = uri == null ? "" : uri;
        mimeType = mimeType == null ? "" : mimeType;
        text = text == null ? "" : text;
    }
}
