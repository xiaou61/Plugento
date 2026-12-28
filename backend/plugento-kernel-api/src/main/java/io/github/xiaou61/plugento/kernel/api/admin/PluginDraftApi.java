package io.github.xiaou61.plugento.kernel.api.admin;

/** 受控模板生成 MCP 工具插件草稿：预览 → 经现有 zip 安装链路校验/安装，不热改宿主。 */
public interface PluginDraftApi {

    record DraftInput(
            String id,
            String name,
            String description,
            String version,
            String trustLevel,
            String toolName,
            String toolDescription,
            String inputSchema,
            String responseTemplate,
            Boolean readOnly) {}

    record DraftPreview(String id, String manifestJson, String serverPy, String readme) {}

    DraftPreview preview(long workspaceId, DraftInput input);

    ExtensionView install(long workspaceId, DraftInput input);
}
