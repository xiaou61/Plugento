package io.github.xiaou61.plugento.kernel.api.widget;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 交互式沙箱 HTML 产物端口（rc.3）：Agent 通过内置工具 html_widget 生成版本化 HTML 小组件，
 * 渲染时运行在独立沙箱 iframe（CSP sandbox、无同源权限），可通过受限 postMessage 通道向宿主回传消息。
 * ADR-0101 起同一产物表承载 MCP Apps（kind=MCP_APP）与 A2UI 声明式产物（kind=A2UI）。
 */
public interface WidgetApi {

    String KIND_HTML = "HTML";
    String KIND_MCP_APP = "MCP_APP";
    String KIND_A2UI = "A2UI";

    record HtmlWidgetView(long id, long sessionId, Long runId, String name, int version, Instant createdAt,
            String kind, String sourceRef, String sourceUri) {

        public HtmlWidgetView(long id, long sessionId, Long runId, String name, int version, Instant createdAt) {
            this(id, sessionId, runId, name, version, createdAt, KIND_HTML, null, null);
        }
    }

    record HtmlWidgetContent(long id, long sessionId, Long runId, String name, int version, String html,
            String kind, String sourceRef, String sourceUri) {

        public HtmlWidgetContent(long id, long sessionId, Long runId, String name, int version, String html) {
            this(id, sessionId, runId, name, version, html, KIND_HTML, null, null);
        }
    }

    /** 产物定义：前端按 kind 渲染（HTML 走沙箱 iframe、MCP_APP 走 JSON-RPC 桥、A2UI 走声明式渲染器）。 */
    record WidgetDefinition(long id, long sessionId, Long runId, String name, int version, String kind,
            String sourceRef, String sourceUri, Map<String, Object> payload) {}

    List<HtmlWidgetView> listBySession(long workspaceId, long userId, long sessionId);

    HtmlWidgetContent getContent(long workspaceId, long userId, long widgetId);

    WidgetDefinition getDefinition(long workspaceId, long userId, long widgetId);
}
