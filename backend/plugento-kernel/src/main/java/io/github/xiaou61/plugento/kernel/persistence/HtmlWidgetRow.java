package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/**
 * 交互式 HTML 产物行（html_widgets；同名按版本号递增保留每一版）。
 * kind：HTML（内置 html_widget）/ MCP_APP（MCP Server ui:// 资源快照，ADR-0101）/ A2UI（声明式 UI 描述）。
 */
public class HtmlWidgetRow {
    public Long id;
    public Long workspaceId;
    public Long sessionId;
    public Long runId;
    public String name;
    public Integer version;
    public String html;
    public Long createdBy;
    public Instant createdAt;
    public String kind;
    public String sourceRef;
    public String sourceUri;
    public String payloadJson;
}
