package io.github.xiaou61.plugento.kernel.api.mcp;

import io.github.xiaou61.plugento.kernel.api.core.ArtifactRef;
import java.util.List;

/**
 * MCP tools/call 归一化结果；{@code structuredContentJson} 为结构化结果原文（JSON 字符串，可空），
 * 供 MCP Apps 界面通过 postMessage 接收 toolresult（ADR-0101）。
 */
public record McpCallResult(String content, boolean error, List<ArtifactRef> artifacts,
        String structuredContentJson) {

    public McpCallResult(String content, boolean error, List<ArtifactRef> artifacts) {
        this(content, error, artifacts, null);
    }

    public McpCallResult {
        content = content == null ? "" : content;
        artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        structuredContentJson = structuredContentJson == null || structuredContentJson.isBlank()
                ? null : structuredContentJson;
    }
}
