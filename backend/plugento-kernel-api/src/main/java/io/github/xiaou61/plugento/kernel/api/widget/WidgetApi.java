package io.github.xiaou61.plugento.kernel.api.widget;

import java.time.Instant;
import java.util.List;

/**
 * 交互式沙箱 HTML 产物端口（rc.3）：Agent 通过内置工具 html_widget 生成版本化 HTML 小组件，
 * 渲染时运行在独立沙箱 iframe（CSP sandbox、无同源权限），可通过受限 postMessage 通道向宿主回传消息。
 */
public interface WidgetApi {

    record HtmlWidgetView(long id, long sessionId, Long runId, String name, int version, Instant createdAt) {}

    record HtmlWidgetContent(long id, long sessionId, Long runId, String name, int version, String html) {}

    List<HtmlWidgetView> listBySession(long workspaceId, long userId, long sessionId);

    HtmlWidgetContent getContent(long workspaceId, long userId, long widgetId);
}
