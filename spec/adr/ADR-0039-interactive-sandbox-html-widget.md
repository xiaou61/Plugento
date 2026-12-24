# ADR-0039 · 交互式沙箱 HTML 产物（版本化 html_widget）

- 状态：Accepted
- 日期：2026-12-24
- 相关：[扩展与槽位](../extensions/extensions-and-slots.md)、[安全与配置](../operations/security-and-config.md)、[前端体验](../frontend/ux.md)

## 背景

原「明确不纳入 rc.3」的交互式沙箱 HTML 产物（对账看板、报表、审批表单等）现纳入 rc.3。威胁模型重点是 XSS、数据外泄与回传通道权限。

## 决策

1. **内置工具**：内核 `HtmlWidgetToolProvider` 注册内置工具 `html_widget{name?, html}`（扩展 id `builtin-html-widget`，只读工具、不要求插件授权），HTML ≤200000 字符；`html_widgets` 表按 `(session_id, name, version)` 保存版本，同名版本号递增、每版保留；写入后广播 `HTML_WIDGET` 会话事件（payload `{widgetId, name, version}`）。
2. **读取接口**：`GET /api/v1/sessions/{id}/widgets` 列出会话产物（Viewer+）；`GET /api/v1/widgets/{widgetId}/render` 返回 `text/html; charset=utf-8`，响应头强制 CSP：`sandbox allow-scripts allow-forms; default-src 'none'; img-src data: https:; style-src 'unsafe-inline'; script-src 'unsafe-inline'; font-src data:; connect-src 'none'; base-uri 'none'; form-action 'none'`，并带 `X-Content-Type-Options: nosniff`、`Cache-Control: no-store`。
3. **前端沙箱**：工作台产出区「交互产物」以 `<iframe sandbox="allow-scripts allow-forms" src="/api/v1/widgets/{id}/render">` 渲染（无 `allow-same-origin`，opaque origin，读不到 Cookie/存储），只接受来自该 iframe `contentWindow` 的 `{type:'widget:message', text}` 文本回传，追加到 Composer 输入框（不自动发送）。
4. **边界**：`connect-src 'none'` 禁止脚本外连，`form-action 'none'` 禁止表单提交外跳；`img-src` 允许 https 仅用于图片展示，可能泄漏点击/加载到外部图片域，属已知取舍。

## 后果（正面 / 代价 / 约束）

- 正面：Agent 可产出可交互、可版本对比的本地 HTML 产物，权限面被 CSP + sandbox 双重限制。
- 代价：内联脚本允许执行（`script-src 'unsafe-inline'`），依赖 iframe sandbox 隔离；CSP 由后端响应头保证，反向代理不得剥离安全响应头。
- 约束：更新 CSP 或放开同源必须新 ADR；产物按会话成员鉴权，公开分享页不渲染交互产物。

## 备选方案与否决原因

- 独立域名/独立 origin 承载产物：隔离更强但需额外域名、证书与路由，本期用 sandbox opaque origin + CSP 等价收敛。
- 前端 `srcDoc` 直出：无法独立下发 CSP 响应头，被否决。

## 参考

- `backend/plugento-kernel/.../tool/HtmlWidgetToolProvider.java`、`plugento-web/.../WidgetController.java`、`frontend/apps/web/src/features/chat/ArtifactsPanel.tsx`
