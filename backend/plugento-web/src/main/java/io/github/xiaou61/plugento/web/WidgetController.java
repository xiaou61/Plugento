package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 交互式沙箱 HTML 产物接口（rc.3）：列表按会话成员鉴权；渲染响应带严格 CSP：
 * sandbox allow-scripts（无同源权限，读不到 Cookie/存储）、禁止外连，只能 postMessage 回传宿主。
 * ADR-0101：同一沙箱承载 MCP Apps（kind=MCP_APP，资源禁用时 403）；A2UI 产物只提供 definition 由前端声明式渲染。
 */
@RestController
@RequestMapping("/api/v1")
public class WidgetController {

    static final String WIDGET_CSP =
            "sandbox allow-scripts allow-forms; default-src 'none'; img-src data: https:; style-src 'unsafe-inline'; "
                    + "script-src 'unsafe-inline'; font-src data:; connect-src 'none'; base-uri 'none'; form-action 'none'";

    private final WidgetApi widgetApi;

    public WidgetController(WidgetApi widgetApi) {
        this.widgetApi = widgetApi;
    }

    @GetMapping("/sessions/{sessionId}/widgets")
    public List<WidgetApi.HtmlWidgetView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long sessionId) {
        return widgetApi.listBySession(user.workspaceId(), user.userId(), sessionId);
    }

    @GetMapping("/widgets/{widgetId}/render")
    public ResponseEntity<byte[]> render(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long widgetId) {
        WidgetApi.HtmlWidgetContent content = widgetApi.getContent(user.workspaceId(), user.userId(), widgetId);
        if (WidgetApi.KIND_A2UI.equals(content.kind())) {
            throw new IllegalArgumentException("A2UI 声明式产物不提供 HTML 渲染，请通过 definition 接口获取描述");
        }
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .header("Content-Security-Policy", WIDGET_CSP)
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body((content.html() == null ? "" : content.html()).getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/widgets/{widgetId}/definition")
    public WidgetApi.WidgetDefinition definition(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long widgetId) {
        return widgetApi.getDefinition(user.workspaceId(), user.userId(), widgetId);
    }
}
