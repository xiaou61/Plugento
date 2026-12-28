# ADR-0053 · 工作台默认回归白蓝企业风 + 主题定制

- 状态：Accepted（2026-12-28 落地，取代 ADR-0052 的默认暖白配色，保留其布局改版；字体、层级、命令栏、空态与输入区布局细化见 ADR-0059）
- 日期：2026-12-28
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)、[ADR-0052](ADR-0052-workbench-warm-paper-ui.md)

## 背景

ADR-0052 把工作台改成了 Claude 风格的暖白纸感，但 Plugento 整体（管理端、登录页、品牌）一直是白蓝企业风。用户反馈工作台默认配色应回到白蓝、不要照搬 Claude 的暖色；同时希望单独提供主题定制能力，让想换风格的用户自行切换。

## 决策

1. **默认白蓝**：工作台默认配色回归白蓝企业风——`#ffffff` 主画布、`#f5f7fb` 侧栏、`#e2e8f0` 边框、`#0f172a` 正文、`#2563eb` 主色；保留 ADR-0052 的结构改版（扁平侧栏、ghost 顶栏操作、居中空态、助手无气泡、悬浮输入卡、空产出区自动隐藏）。
2. **语义令牌**：工作台颜色统一收进 `--wb-*` 变量（背景/侧栏/表面/气泡/边框/墨色/强调色/阴影等）；暖白配色收为可选主题，只在 `html[data-wb-theme='warm'] .plugento-web-shell` 下覆盖变量。
3. **主题定制**：侧栏底部用户区新增「主题」按钮（懒加载 `shared/theme/ThemeControl`），Popover 提供：
   - 预设：白蓝（默认）/ 暖白（原 ADR-0052 配色）
   - 强调色：原生颜色选择器覆盖 `--wb-user-accent`；「恢复默认」重置为白蓝 + 默认强调色
   - 偏好保存在浏览器 `localStorage`（key `plugento.workbench.theme`），首屏前由 `apps/web/index.html` 内联脚本应用，避免闪烁；仅作用于工作台，管理端/登录页/网关管理页不变。
4. 强调色的深色/柔和底/边框用 `color-mix()` 从 `--wb-accent` 派生，预设切换只需改 `--wb-accent-default`。

## 后果

- 正面：默认视觉与整体白蓝企业风一致；暖白观感保留为可选主题；用户可自定义强调色；作用域仅限工作台，不影响管理端。
- 代价：新增一小段主题状态、懒加载浮层与首屏内联脚本；工作台主题相关 CSS 变量增多。
- 约束：工作台新增颜色必须使用 `--wb-*` 变量，不写死主题色；管理端继续遵循 ADR-0003。

## 备选方案与否决原因

- 只保留白蓝或只保留暖白：用户明确要求白蓝默认 + 可定制主题，单一主题不满足。
- 服务端保存主题偏好：需要用户配置表与接口，当前只要本地浏览器偏好，避免扩大范围；后续需要跨设备同步再开 ADR。
- 引入主题切换库：不必要，`--wb-*` + CSS 变量 + 少量 React 状态即可。

## 参考

- 实现：`frontend/apps/web/src/layout/workbench.css`、`features/sessions/sessions.css`、`features/chat/chat.css`、`shared/theme/ThemeControl.tsx`、`shared/theme/theme.css`、`apps/web/index.html`、`features/sessions/SessionSidebar.tsx`
- 测试：`apps/web/src/App.test.tsx`、`SessionTimeline.test.tsx`
