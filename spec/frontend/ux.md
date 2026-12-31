# 04 · 前端与用户体验

> 状态：Active · 版本：`0.0.2-rc.1`（0.0.2-rc.1 范围已全部落地） · 更新：2026-12-31

## 1. 设计方向

- **简约白蓝企业风**：纯白卡片 + `#f5f7fb` 浅灰蓝画布 + 细边框（`#e2e8f0`）+ 克制的轻阴影，主色 `#2563eb`；不使用毛玻璃/渐变叠层。
- **工作台视觉（ADR-0053 / ADR-0059）**：工作台默认沿用白蓝企业风（`#ffffff` 主画布、`#f5f7fb` 侧栏、`#e2e8f0` 边框、`#0f172a` 正文、`#2563eb` 主色），并保留 ADR-0052 的布局改版（扁平侧栏、居中空态、助手无气泡、悬浮输入卡、空产出区自动隐藏）；按 Fluent 2 模式重排操作层级（ADR-0059）：侧栏新会话为实心强调色主按钮，品牌 mark 与登录页蓝渐变 P 一致，用户区为「主题 + 退出」用户菜单（含白蓝/暖白预设与自定义强调色，偏好存 localStorage 仅作用于当前浏览器的工作台）；顶栏运行状态在标题旁，次要操作收进 `⋯` 下拉，办公/编码模式在输入区；空态为动效头像 + 标题 + 4 个可点开场提示；输入区工具收在同一底部行。管理端、网关管理页与登录页保持白蓝企业风。
- **大厂规范参照（ADR-0059）**：工作台参照 Microsoft Fluent 2（命令栏 + 溢出菜单 + 中性底 + 单一强调色）；管理端表格参照 IBM Carbon DataTable（选中行后浮出批量操作条、页头只留一个主操作）；不采用 Apple HIG / Material 3 的移动端招牌组件。
- **字体**：自托管 IBM Plex Sans（拉丁）+ IBM Plex Sans SC（中文）+ IBM Plex Mono（代码/ID/数字），中文回退 PingFang SC / HarmonyOS Sans SC / Microsoft YaHei UI；不再使用 Inter。
- **少自研、多复用开源**：业务页面只用 `@plugento/ui` 导出的组件，底层为 Ant Design 6、Ant Design X 2（对话类）、ProComponents 3（ProTable/ProForm/ProLayout 等）、cmdk（命令面板）、dnd-kit（拖拽排序）；自研仅在通用库缺口处（`PagedTable`、`AgentIcon`、`AnimatedAgentAvatar`、`MarkdownContent`、`CommandPalette`、`SortableList`、主题 token）。
- **组件库即产品资产**：`@plugento/ui` 是团队自己维护的组件库入口，所有应用禁止直接依赖 antd/ant-design-x/pro-components，统一由它二次导出。
- **中文优先**：管理端分组、槽位、审计动作、错误提示均为中文；AntD/X locale 统一 zh_CN。

## 2. `@plugento/ui` 设计令牌

令牌集中在 `frontend/packages/ui/src/theme.tsx`（`plugentoTheme` + `PlugentoProvider`），全局样式变量在 `frontend/packages/ui/styles/base.css`。

| 类别 | 令牌 |
| --- | --- |
| 颜色变量 | 定义在 `base.css` 的 `:root`（`--pl-*`）；`theme.tsx` 的 AntD token 保持同值字面量 |
| 主色/品牌 | `--pl-primary` `#2563eb`、`--pl-primary-strong` `#1d4ed8`（悬停/链接）、`--pl-primary-soft` `#eff4ff`、`--pl-primary-soft-strong` `#dbeafe`、`--pl-primary-border` `#bfdbfe`、`--pl-primary-border-strong` `#93c5fd`；品牌渐变 `--pl-brand-deep` `#0b2a6f`、`--pl-brand` `#1746b8`、`--pl-brand-bright` `#3b82f6` |
| 状态 | `--pl-success` `#16a34a` / `--pl-success-soft` `#ecfdf3`；`--pl-warning` `#b45309` / `--pl-warning-soft` `#fffcf5` / `--pl-warning-border` `#f0d9a8`；`--pl-error` `#dc2626` / `--pl-error-soft` `#fef2f2` / `--pl-error-border` `#fecaca` |
| 背景 | `--pl-on-accent` `#ffffff`（彩底白字）、`--pl-bg` `#f5f7fb`、`--pl-surface` `#ffffff`、`--pl-surface-subtle` `#f8fafc`、`--pl-surface-tint` `#f8fbff`、`--pl-fill` `#f1f5f9` |
| 文字 | 主 `--pl-ink` `#0f172a`、次 `--pl-ink-soft` `#475569`、辅助 `--pl-ink-muted` `#64748b`、弱化 `--pl-ink-faint` `#94a3b8`、深底反白 `--pl-ink-inverse` `#e2e8f0` |
| 边框 | 常规 `--pl-border` `#e2e8f0`、弱/分割线 `--pl-border-soft` `#eef2f7`、强调 `--pl-border-strong` `#cbd5e1` |
| 间距 | 4px 基准刻度 `--pl-space-4/8/12/16/20/24/32/40/48/64`（后缀即像素值）；共享样式（`base.css`、`admin-layout.css`、`shared/ui.css`）的 padding/margin/gap 只取这几档，仅 1–2px 微调保留原值 |
| 圆角 | 行内码/引用 4（`--pl-radius-xs`）、小件 6（`--pl-radius-sm`：标签、小按钮）、控件与输入 8（`--pl-radius`：按钮、输入、图标底、表格容器）、卡片面板 12（`--pl-radius-lg`：AntD Card/Modal、列表面板、市场卡片、分页条、输入卡）、登录壳 24（`--pl-radius-xl`）、胶囊 999（`--pl-radius-pill`） |
| 字号 | 11/12/13/14/16/18/20/24/32（`--pl-font-xs/sm/md/base/lg/xl/2xl/3xl/display`）；空态/欢迎标题 24、面板标题 16、正文 14、辅助 12；Markdown 标题 h1 20 / h2 18 / h3 16 / 正文 14 |
| 阴影 | `0 1px 2px rgba(16,24,40,.04), 0 4px 12px rgba(16,24,40,.04)`；工作台卡片只用边框，阴影仅给悬浮元素（输入卡、弹层） |
| 字体 | `'IBM Plex Sans','IBM Plex Sans SC','PingFang SC','HarmonyOS Sans SC','Microsoft YaHei UI','Microsoft YaHei','Segoe UI',system-ui,...`，14px；代码/ID/数字用 `--pl-font-mono`（`'IBM Plex Mono', ui-monospace, SFMono-Regular, Consolas, monospace`）。字体由 `@plugento/ui` 依赖的 `@fontsource/ibm-plex-sans`（400/500/600）、`@fontsource/ibm-plex-sans-sc`（400/600）、`@fontsource/ibm-plex-mono`（400/500）自托管，`base.css` 顶部 `@import`（ADR-0059）；不使用 Inter |
| 控件高度 | 36；顶栏 64 |
| 导航 | 悬浮 `#f5f8ff`/`#1d4ed8`；选中 `#eef4ff`/`#1d4ed8`；分组标题 12px `#94a3b8` |

组件级调整（Layout/Menu/Table/Card/Modal/Drawer/Button/Input/Select/Tabs/Pagination/Message）同文件维护；修改主题只改这里，不在业务页面写样式覆盖。间距/圆角/字号/颜色变量定义在 `base.css` 的 `:root`，共享样式与各业务页面私有 CSS（管理端 feature CSS、工作台 `workbench.css`/`sessions.css`/`chat.css`/`theme.css`、`gateway-admin/styles.css`）统一引用 `var(--pl-*)`，不写死 px 或色值；工作台区域的颜色用 `--wb-*` 主题变量（`workbench.css` 内定义白蓝默认与暖白预设，自定义强调色经 `--wb-user-accent` 注入）。TSX 内联样式与 SVG `fill`/`stroke` 同样引用 `var(--pl-*)`（已实测 Chromium 下 `fill="var(--pl-*)"` 生效）。保留字面值的例外：`base.css` 的 GitHub Light 语法高亮配色、`gateway-admin` 的上下文分块 5 类分类色板（`styles.css` 与 `RequestDetail.tsx` 同一套）、`theme.tsx` 的 AntD token、`renderMermaid.ts` 的 Mermaid `themeVariables`、`UserMenuPanel.tsx` 的预设色卡、`LoginShell.tsx` 的品牌插画 SVG、`FlowPage.tsx` 两个阶段专用色（选路靛蓝 `#4f46e5`、开始浅蓝 `#60a5fa`）、阴影/发光与白 alpha 叠加的 rgba、`workbench.css` 的 `--wb-*` 定义块；另 1–2px 微调、负外边距重叠与 `max()/calc()` 居中表达式保留原值。TSX 内联 `style` 的 padding/margin/gap/borderRadius/fontSize 与 `<Flex gap={N}>` 同样引用令牌（图标字号、`theme.tsx`/`renderMermaid.ts` 配置、`AgentIcon` 动态尺寸除外）；CSS 的 `!important` 保留，多数用于覆盖 AntD CSS-in-JS 运行时注入的同权重样式，去掉需逐页视觉回归。

### 2.1 通用组件

- **`PagedTable`**：基于 `ProTable`，默认每页 10、可选 10/20/50、显示总数（`共 N 条`）、快速跳页；所有管理端列表页必须使用。导出 `DEFAULT_PAGE_SIZE`、`PAGE_SIZE_OPTIONS`。`rowSelection` 等 ProTable 属性原样透传；默认 `tableAlertRender={false}` 关闭 ProTable 自带批量提示条，批量操作统一由业务页的 `BulkActionBar` 承担（ADR-0059）。
- **`BulkActionBar`**（`apps/admin/src/shared/ui.tsx`，ADR-0059）：管理端表格批量操作条（Carbon DataTable 模式）。`count`（已选数量）+ `onClear`（取消选择）+ 操作按钮插槽；选中行后显示在表格上方（强调色浅底 + 细边框，左侧「已选 N 项」，右侧批量操作与「取消选择」），未选中时不渲染。首批接入成员（批量移除）、Webhook 触发器与定时任务（批量启用/停用/删除），逐项调用现有单条接口并汇总成功/失败数。
- **`CommandPalette`**（cmdk + AntD `Modal`，见 [ADR-0057](../adr/ADR-0057-command-palette-and-sortable-list.md)）：⌘K 命令面板。`open` / `onOpenChange` + `items`（`{ id, label, group?, description?, keywords?, icon?, shortcut?, disabled?, onSelect }`），按 `group` 分组，`label` / `description` / `keywords` 参与搜索过滤，空态 `emptyText`（默认「没有匹配的结果」），选中后先 `onSelect` 再关闭，打开后自动聚焦输入框；样式在 `base.css` 的 `.plugento-command-*`。本次只封装组件，未接入具体页面。
- **`SortableList`**（dnd-kit，见 [ADR-0057](../adr/ADR-0057-command-palette-and-sortable-list.md)）：垂直可拖拽排序列表。`items` + `getId` + `onReorder(next)` + `renderItem(item, index, handle)`（`handle` 为内置 `HolderOutlined` 拖动手柄节点，`aria-label="拖动排序"`），Pointer（移动 4px 激活）/ Keyboard（空格拿起、方向键移动、空格放下、Esc 取消，中文无障碍播报）双传感器，仅垂直轴移动，`disabled` 禁用拖拽；样式在 `base.css` 的 `.plugento-sortable-*`。已接入管理端工作流编辑弹窗的步骤排序（`apps/admin/src/features/workflow/steps.ts` 的 `reorderSteps` 负责重排后换算条件分支目标）。
- **rc.3 工作台新增交互**（仍只用 `@plugento/ui` 受控导出，工作台默认白蓝与主题定制见 ADR-0053）：会话角色与成员标签、分享弹窗（`Modal` + `Select`/`Input` + 成员列表）、在场头像（`Avatar`/`Tooltip`）、Composer 发送目标 `Segmented` 与 `@` 提及面板、时间线 `chat` 类型消息样式与发送人标签；rc.4 分支协作（ADR-0054）：侧栏分支树与「分支/已采纳」标记、分支顶栏来源主线与「返回主线 / 采纳到主线」、消息操作「从此创建分支」、主线时间线 `branch-merged` 成功提示条；rc.3 扩展项：头部站内通知铃铛（`Popover` + 列表 + 全部已读，懒加载分包）、聊天消息「编辑/撤回」行内操作与「已编辑」/已撤回样式、分享弹窗「跨工作区搜索」开关与「免登录公开分享」链接创建/撤销、分享弹窗成员行「设为所有者」（`Popconfirm` 确认，转移后关闭并刷新角色）、侧栏共享会话行「退出会话」图标按钮（`Popconfirm` 确认，退出当前会话时回 `/`）、公开只读页 `/share/:token`（懒加载分包）、产出区「交互产物」版本切换与沙箱 iframe、聊天消息操作插槽 `ExtensionSlot`（内置「复制」）
- **rc.4 工作台新增交互**：`ask_user_question` 工具调用（结果非失败且参数可解析）渲染为澄清问题卡片（`Card` + 选项 `Button` + 自由文本 `Input`，`shared/clarify.ts` 解析/拼接；单选点选项直接发送选项文字，多选/多题点「发送回答」；其后再有用户消息、只读角色或公开分享页为只读；参数非法/工具失败回退普通工具卡片），回答走现有 `submitMessage(..., 'agent')` 创建新 Run
- **`LoginShell`**：系统工作台与管理端共用的登录页外壳（白蓝分栏企业风）：左侧深蓝渐变品牌区（品牌 mark、胶囊标语、主标题/说明、能力特性列表、底部流动 SVG 路径动画与脚注），右侧浅色表单区（白色登录卡 + 品牌 mark + 标题/副标题 + 表单插槽 + 版权行）；支持 `features`、动态插槽与 `<900px` 单列响应式、`prefers-reduced-motion` 关闭动画。
- **`SsoLoginButtons`**：登录表单下方的企业登录入口；调用 `GET /api/v1/auth/sso/providers`，有启用提供方时显示分隔线与企业 SSO / 企业微信登录按钮（跳转 `/api/v1/auth/sso/{key}/login?returnTo=`），未配置时不渲染。
- **`AgentIcon`**：`icon` 为 `/...`、`http(s)://...` 时渲染图片（`<img>` 裁剪圆角），否则按 emoji/文本渲染，空值回退 `🤖`；尺寸通过 `size` 控制。
- **`AnimatedAgentAvatar`**（从 `@plugento/ui/avatar` 子路径导入，避免其他应用入口打入 Bloub 依赖，见 [ADR-0056](../adr/ADR-0056-animated-agent-avatar-bloub.md)）：包装 [Bloub](https://github.com/meowsora/bloub)（MIT，WebGL 2 实时渲染）的动效 Agent 头像，`state` 取 `idle / think / work / speak`，`size` 控制边长（默认 40），`avatar` 传外观配置（`shape / color / material / expression`，白名单与后端一致；子路径同时导出 `AGENT_AVATAR_SHAPES/COLORS/MATERIALS/EXPRESSIONS`、`DEFAULT_AGENT_AVATAR`、`resolveAgentAvatarLook` 供选择器复用），缺省或非法字段回退默认蓝色圆形扁平、自然表情；Bloub 画布经 `React.lazy` 动态加载体积分包，不占首屏；Bloub 3.0 默认全页共享一个离屏 WebGL 2 上下文（各头像画布用 `bitmaprenderer` 接收位图，仅不支持 OffscreenCanvas 位图传输的浏览器才每画布独立上下文），视口外/隐藏标签页实例自动暂停。`onRenderStatus` 为 `unavailable` / `error`（无 WebGL 2、渲染错误）、分包加载失败或渲染异常、`prefers-reduced-motion: reduce` 时退回静态 `AgentIcon`（同 `icon` / `size`）；上下文丢失（`lost`）由 Bloub 自动恢复，不永久降级。全部 Agent 展示位都用 `AnimatedAgentAvatar`：聊天页顶栏 40px（按运行状态切换）、空态 44px（idle，外观取当前 Agent 的 `avatar` 配置）、侧栏 Agent 列表与「其他对话」「共享给我的」分组 26px（分组非单 Agent，用默认/固定外观区分）、管理端 Agent 市场卡片与模板卡片 36px（模板与外部运行底座列表用默认外观）、向导确认摘要 44px（取表单 `avatar`），`AgentIcon` 仅在降级时回退显示；管理端 Agent 向导「基本信息」的「图标」字段预览也是 `AnimatedAgentAvatar`（64px，外观取同一表单的 `avatar` 配置，`icon` 作静态回退），其下「动效头像外观」字段（`AgentAvatarStyleField`：形状/颜色/材质/表情下拉 + 恢复默认）实时驱动该预览。
- **`MarkdownContent`**（从 `@plugento/ui/markdown` 子路径导入，避免管理端入口打入 Markdown/KaTeX/Mermaid 依赖）：Agent 输出 Markdown 渲染（包装 `@ant-design/x-markdown`，见 [ADR-0029](../adr/ADR-0029-agent-output-markdown-rendering.md)）。`content` + `streaming`；流式期按标题分段增量解析（`incremental`）、半截强调/行内码/链接文字按已写完显示（`incompleteMarkdown: 'complete'`）、新文本淡入 + 尾光标 `▋`（`prefers-reduced-motion` 下关闭动画），结束后按最终原文一次性渲染；中文标点紧邻强调（`**重点：**后文`）按 `marked-cjk-friendly` 规则生效（仅 CJK 紧邻定界符时采用，纯英文不变）。代码块自绘头部（语言名 + 复制按钮，围栏未闭合显示「生成中」并禁用复制，流式期 `pre` 贴底跟随、上滚取消），语法高亮按需注册 refractor 常用语言（未知语言、超过 5 万字符的块回退纯文本）；表格包横向/纵向滚动容器（限高 360px、表头吸顶）；公式（KaTeX 插件）与 Mermaid 按需懒加载——Mermaid 仅在围栏闭合后出图（`securityLevel: 'strict'`、白蓝主题变量），失败回退源码并提示「图表渲染失败，显示源码」；原始 HTML 一律转义为文本；链接仅放行 `http(s)`/`mailto`/相对地址，外链 `target="_blank" rel="noopener noreferrer"`；图片默认只加载同源/相对/`blob:`，外链与 `data:` 显示「图片已隐藏」占位；行内引用 `[n]`（`citationRanks` + `onCitationClick`）仅在命中传入引用序号时渲染为可点击角标，未命中或未传时保持原文，行内代码与普通链接 `[n](...)` 不受影响。样式集中在 `packages/ui/styles/base.css` 的 `.plugento-md`。
- **`A2uiRenderer`**（`@plugento/ui/a2ui` 子路径导出，**不进 `@plugento/ui` 主入口**，工作台按需 `React.lazy` 懒加载独立 chunk）：A2UI 声明式界面渲染器（ADR-0101）——组件白名单 `Card/Stack/Text/Table/Form/Input/Select/Button/Badge/Alert/Divider/List`，`{{path}}` 数据插值纯文本、不解析 HTML/脚本，未知组件/重复 id 忽略并告警；`onAction({action,payload,values})` 回传；单测 `A2uiRenderer.test.tsx`。
- **`JsonView`**（`@plugento/ui` 入口导出，样式在 `base.css` 的 `.plugento-json-view-*`）：只读 JSON / 文本查看器。`value` 可为对象（直接序列化）或字符串（先按 JSON 解析，失败按普通文本展示）；合法 JSON 两空格缩进并高亮（键/字符串/数字/布尔/null/标点，配色同 Markdown 代码块 GitHub Light），头部显示 `JSON`/`文本` 标签与复制按钮（复制格式化后的文本）；`maxHeight` 控制滚动区高度（默认 360）；词法用单条正则实现，不引入 refractor，避免进各应用首屏 chunk。已接入管理端操作日志详情（请求参数、变更差异）、运行追踪（步骤请求/响应、事件载荷）、MCP 网关（入参 Schema、试调用返回内容与 structuredContent）、扩展草稿预览、工作流运行详情（运行输入、步骤输出）。
- **`PlugentoProvider`**：包裹 `XProvider(theme, locale)` 与 AntD `App`。
- **站点图标（favicon）**：`web` / `admin` / `gateway` 三个前端应用在 `public/` 下各放一套相同图标并在 `index.html` 引用——`favicon.svg`（蓝渐变圆角方块 `#0b2a6f → #1746b8 → #2563eb` + 白色 P 字母标，与 `LoginShell` 品牌 mark 一致）、`favicon.ico`（16/32/48 回退）、`apple-touch-icon.png`（180 满版方形）；admin 构建后引用 `/admin/favicon.*`，gateway 图标随 `gateway/internal/web/dist` 内嵌进路由网关静态资源。
- 其他从开源库二次导出：`Layout/Menu/Table/Form/Modal/Drawer/Tabs/Timeline/Upload/...`、`Bubble/Conversations/Sender/Welcome/ThoughtChain/Attachments/Prompts`、`ProTable/ModalForm/ProForm*/ProCard/PageContainer/QueryFilter/ProLayout`、全部 `@ant-design/icons`。
- 图标上传后端接口：`POST /api/v1/agent-profiles/icon`，返回 `/api/v1/agent-icons/<uuid>.<ext>` 公开 URL。

## 3. 包结构

```
frontend/
  pnpm-workspace.yaml
  package.json          lint / test / typecheck / build 统一脚本
  eslint.config.js      ESLint flat config（UI 边界、禁止跨应用、core 不依赖 React）
  vitest.config.ts      Vitest + jsdom 配置
  apps/web      → @plugento/web     工作台（Vite）
  apps/admin    → @plugento/admin   管理端（Vite，路由 basename=/admin）
  apps/gateway  → @plugento/gateway-ui 模型路由网关管理端（Vite，产物输出到 gateway/internal/web/dist）
  packages/core → @plugento/core    框架无关：ApiClient/ApiError、apiRequest 兼容层、auth/capabilities API、streamSse、共享类型
  packages/app-kit → @plugento/app-kit  React 应用层：AppProviders(QueryClient)、AuthProvider/useAuth、CapabilitiesProvider/useCapabilities，复导出 useQuery/useMutation/useQueryClient
  packages/ui   → @plugento/ui      组件库与主题
  packages/gateway-admin → @plugento/gateway-admin 路由网关管理页
  packages/plugin-ui → @plugento/plugin-ui iframe 插件 UI 宿主
  e2e           → 零依赖 HTTP smoke + Playwright 登录冒烟
```

- 架构约定（详见 [ADR-0027](../adr/ADR-0027-frontend-modular-architecture.md)）：
  - 路由即状态：管理端页面 URL 为 `/admin/<tab>`（如 `/admin/agents`、`/admin/knowledge`、`/admin/settings`），`/admin/` 默认重定向 `/admin/agents`；生产 nginx 需把 `/admin/*` 回退到 `admin/index.html`。
  - 工作台路由化（rc.3，ADR-0034）：`apps/web` 引入 `react-router-dom`（与 admin 同版本 `^7.18.8`），路由 `/`（默认落地）与 `/chat/:sessionId`（会话深链，刷新/直达/后退可用；未登录跳登录页后回原地址）；点击/新建/切换会话同步 URL，非法或无权会话显示统一「会话不存在或无权访问」空态且不暴露存在性；生产 nginx 需把 `/chat/*` 回退到 `apps/web` 的 `index.html`。
  - 页面按业务 feature 垂直切片（`features/<domain>/{index.tsx,api.ts,types.ts,Page.tsx,components}`），feature 间禁止深层互相 import；公共壳层与登录/能力/请求放到 `@plugento/app-kit` 与 `@plugento/core`；跨 feature 的 `shared/` 提供分页请求、格式化、通用面板与共享视图类型。
  - 能力清单驱动菜单/路由：`app/navigation.tsx` 是唯一的管理端路由/菜单注册表，feature 在 `index.tsx` 声明 `capability?: string`，菜单与路由按 `/api/v1/capabilities` 过滤；不再在页面里硬编码可选模块布尔变量。
  - 迁移进度：Phase 1/2 已完成管理端全部 17 个页面拆分为 `features/<domain>/`（路由级懒加载）与壳层 `layout/AdminLayout.tsx`（含 `Outlet` 的 `refreshToken` 刷新信号）；旧 `legacy/LegacyAdminApp.tsx` 已移除，`McpGatewayPanel` 已迁入 `features/mcp-gateway/`，`/admin/runs?runId=` 深链仍可直达运行详情，审计详情抽屉统一复用 `shared/ui.tsx` 的 `AuditLogDetailDrawer`。
  - 工作台迁移进度（Phase 3）：`apps/web/src/App.tsx` 只保留应用壳层与认证/会话/聊天流程编排（rc.3 Phase A 已引入 `react-router-dom`，路由 `/` 与 `/chat/:sessionId` 落地，深链由路由参数驱动加载会话；Phase B 已落地 Composer 发送目标切换「对 Agent / 对成员」与 localStorage 记忆、`@` 提及面板（Agent + 成员目录）、`CHAT_MESSAGE` 时间线（聊天标记、`@` 高亮、按发送人左右样式）与用户消息发送人标签、会话级 SSE 订阅（按事件 id 去重合并、`presence.updated` 在场显示、403/404 停止重连并显示无权空态））；拆分为 `features/auth`（`LoginPage`/`useWebAuth`）、`features/sessions`（`SessionSidebar`/`useWorkspaceSessions`/`api`）、`features/chat`（`useChatSession`/`ChatHeader`/`MessageList`/`Composer`/`ArtifactsPanel`/`api`）、`features/citations`（`CitationDrawer`）、`features/summary`（`SessionSummaryCard`）、`features/memory`（`MemoryDrawer`/`api`）与 `features/knowledge`（`useKnowledgeEnabled`），共享类型/格式化/Agent 判定在 `apps/web/src/shared/`。
  - 业务应用只从 `@plugento/ui` 导入 UI 组件；`@plugento/ui` 采用显式受控导出（实际使用的 AntD / Ant Design X / ProComponents 组件、图标与类型白名单，移除 `export *`），`@plugento/core` 不依赖 React；`packages/ui` 已纳入 `pnpm -r typecheck`。
  - 样式分层（Phase 4）：全局基础样式与主题 token 在 `packages/ui/styles/base.css` + `packages/ui/src/theme.tsx`；管理端布局在 `apps/admin/src/layout/admin-layout.css`、共享列表/卡片/日志样式在 `apps/admin/src/shared/ui.css`、各 feature 私有样式随 `features/<domain>/*.css`；工作台布局在 `apps/web/src/layout/workbench.css`、会话侧栏/聊天样式分别在 `features/sessions/sessions.css` 与 `features/chat/chat.css`；布局静态样式放 CSS，不再堆积内联 style。
  - 前端工程化门槛（Phase 4）：`pnpm lint`、`pnpm format:check`（含 admin/web/ui/core/app-kit 源码与 scripts）、`pnpm test`（core HTTP、app-kit Provider、UI AgentIcon/AnimatedAgentAvatar/MarkdownContent/CommandPalette/SortableList、管理端路由注册表、工作台会话切换/纪要/引用测试）、`pnpm -r typecheck`、`pnpm -r build`、`pnpm bundle:check`（gzip 产物体积预算：管理端首屏 ≤950 KB、单 chunk ≤420 KB、含懒加载合计 ≤1100 KB；工作台首屏 ≤480 KB、单 chunk ≤480 KB、含懒加载合计 ≤1600 KB——首屏按 `dist/index.html` 的入口脚本与 modulepreload 统计，公式与 Mermaid 懒加载 chunk 不计入首屏）随 CI 执行。
- 构建/校验：`cd frontend && pnpm -r build`（各包 `tsc` + Vite build）；`pnpm lint`（ESLint）、`pnpm test`（Vitest）、`pnpm -r typecheck`、`pnpm bundle:check`；CI 同步执行。
- 开发代理：Vite dev server 将 `/api` 代理到后端（默认本地 `http://localhost:8080`，可用环境变量覆盖）；生产由 nginx 同源反代，无需配置 API 基地址。
- 会话：浏览器不保存任何 Token（并清理旧版 `plugento.accessToken` localStorage 残留）；`apiRequest` / `api` / `uploadForm` / `streamSse` / 下载均使用 `credentials: 'same-origin'` 自动携带 HttpOnly Cookie；页面加载调用 `/api/v1/auth/me` 恢复登录态，401 回到登录页；退出调用 `/api/v1/auth/logout` 吊销会话并清 Cookie。

## 4. 工作台（`apps/web`）

单页三栏/两区结构（`App.tsx` 壳层 + `features/auth|sessions|chat|citations|summary|memory|knowledge`）：

1. **左侧栏（默认 264px，可拖拽 200–480px）（按 Agent 分组；浅蓝灰底、扁平行、无卡片嵌套，ADR-0053 / ADR-0059）**：顶部品牌（蓝渐变方形 P 标，与登录页一致 + Plugento，不再放退出按钮）；全宽「新会话」为实心强调色主按钮（使用当前选中的 Agent）；会话历史搜索框（浅色填充，右侧 `⌘K` / `Ctrl K` 提示，`Ctrl/⌘+K` 聚焦；输入 300ms 防抖调用 `GET /api/v1/sessions/search`，展示匹配会话行）；rc.3 共享给我的会话显示所有者与我的角色（所有者/编辑者/参与者/查看者）角标，点击进入 `/chat/<id>`；共享会话行尾有「退出会话」图标按钮（`Popconfirm` 确认后调用 `DELETE /api/v1/sessions/{id}/members/me`，从列表移除，当前会话（含路由参数兜底）则清空并回到 `/`）；下方「智能体」列表按 Agent 分组：每个 Agent 为一行（`AnimatedAgentAvatar` 26px（外观取该 Agent 的 `avatar`）、名称、外部标签、`N 个对话`、`+` 新建会话与展开/收起箭头），当前 Agent 仅名称用强调色 + 图标浅强调底；其下缩进展示该 Agent 的会话行（小圆点、标题单行省略、相对时间 `刚刚 / N分钟前 / N小时前 / N天前 / MM-DD`，分支会话带「分支 / 已采纳」小标并按 `parentSessionId` 缩进挂在父会话下形成分支树（含父会话成员继承可见的跨用户分支；父会话不可见时按普通行展示）），当前会话为浅强调底 + 强调色文字（无阴影）；点击 Agent 行切换新会话目标 Agent；底部为无边框用户行按钮（头像 + 姓名 + ⋯），点击打开用户菜单（懒加载 `UserMenuPanel`：姓名与角色、主题定制预设白蓝/暖白 + 强调色选择 + 恢复默认、退出登录，仅当前浏览器生效）。会话一次请求 `page=1&size=100` 后按 `agentProfileId` 分组，侧栏不再分页；没有 Agent 归属的会话归入「其他对话」组，共享会话归入「共享给我的」组（两个分组头也用 26px 动效头像，分别用默认外观与固定 cloud/purple/smile 外观区分）。
2. **顶栏（58px 白底 + 细分隔线，操作降噪为 ghost 文字按钮，ADR-0053；分支协作 ADR-0054；动效头像 ADR-0056）**：左侧为当前 Agent 的 40px 动效头像（`AnimatedAgentAvatar`，外观取当前 Agent 的 `avatar` 配置，按运行状态切换 `idle` / `think`（思考中或等待确认）/ `work`（工具执行中）/ `speak`（流式输出中），不可用时回退静态 `AgentIcon`）；右侧两行：当前会话标题（14px 半粗，分支会话带「分支 / 分支 · 已采纳」小标，设置分支配额时追加 ` · 限额 <M> M`）与当前 Agent 的名称/分类/绑定技能（11.5px 次级色，分支会话前缀 `来自主线「<主线标题>」 · `）；分支会话提供「返回主线」与「采纳到主线」（分支 ACTIVE 且编辑器+，`Popconfirm` 确认后调用 `POST /sessions/{id}/merge`，成功后刷新列表并跳到主线看到采纳提示）；`分叉会话` 按钮更名为「创建分支」；rc.3 显示会话成员数（`UserOutlined` + `N 位成员`，Tooltip 说明含所有者/编辑者/参与者/查看者）与在场在线人数（绿点 + `N 人在线`，Tooltip 显示当前在线成员名）与「分享」按钮（仅 Owner 打开分享弹窗：成员搜索 `GET /api/v1/member-directory?q=`、选择角色（查看者/参与者/编辑者）、已分享成员列表改角色/移除/「设为所有者」（`Popconfirm` 确认，转移成功后关闭弹窗并刷新会话与列表）、所有者行仅显示「所有者」不可移除、复制链接 `${origin}/chat/<sessionId>`；收到 `session.event` 的 `NOTICE(kind=owner-transferred)` 后刷新会话详情与侧栏角色）；右侧操作：`清空上下文`（Popconfirm 确认，保留历史）、`压缩上下文`、`分叉会话`（运行中禁用）、知识库开启时的「记忆」「刷新纪要」（手动刷新仅 Participant+；查看纪要 Viewer+）、办公/编码模式 `Segmented` 切换，以及运行状态徽标（运行中/就绪）。**按角色裁剪**：Viewer 隐藏全部写操作与输入区（只读时间线 + 可确认看流 + 可反馈）；Participant 隐藏清空/压缩/分叉/重新生成与分享，且只对自己发起的 Run 显示确认卡/取消/取消排队；Editor 显示上下文操作与所有 Run 的确认/取消但隐藏分享/删除；Owner 显示全部。
3. **聊天主区（默认白蓝，ADR-0053 / ADR-0059）**：空状态为居中动效头像（`AnimatedAgentAvatar` idle）+ 标题「开始一次 Agent 任务」+ 说明 + 4 个可点开场提示（两列卡片，点击只把提示文字填入输入框，不自动发送）；助手消息无气泡直接排版 Markdown，用户消息为浅蓝灰右对齐气泡；存在会话纪要时顶部展示「会话纪要」卡片（覆盖至第 N 条消息 + 刷新按钮）；消息时间线按 `SessionDetail.events` 完整恢复（rc.3 起 `USER_MESSAGE`/`QUEUED_MESSAGE` 显示发送人姓名，新增 **`chat` 类型时间线项**：人类聊天消息按发送人样式展示并带「聊天」标记，`@Agent`/`@成员` 高亮，`mentions` 只做展示不通知）：用户/助手 `Bubble`（助手消息与实时流式气泡用 `MarkdownContent` 渲染 Markdown——代码高亮/复制、表格横滚、链接与外链图片安全默认值，行内引用 `[n]` 可点击打开引用来源抽屉，流式期增量解析不露原始标记；失败保留的部分回答带「已中断」标签）、可折叠「思考过程」、计划卡片、工具卡片（执行中/完成/失败；办公模式显示中文步骤名 + 「数据改动：…」摘要且不展示原始参数 JSON，编码模式显示原始工具名 + 可展开参数块；结果可展开）、通知条（恢复/降级/取消/中断）、上下文边界分隔线（压缩时展示「此前对话摘要」卡片）；实时运行按 SSE 增量在时间线尾部渲染思考、计划、工具、流式回复，结束后刷新事件；消息区仅在用户贴底（距底 ≤48px）时自动跟随新内容，上滚后停止跟随并显示「回到底部」按钮，打开/切换会话回到顶部并恢复跟随；长会话历史时间线按事件 `useMemo` 缓存并让行组件 `memo` 化，`.plugento-timeline-row` 用 `content-visibility: auto` + `contain-intrinsic-size` 跳过视口外渲染；助手消息下方展示可点击的引用标签 `[n] 文档名 · 锚点`（打开「引用来源」抽屉）；消息悬停操作：用户消息「回退到这里」；助手消息「复制」「查看原文/查看渲染」「有帮助 / 没帮助」（再次点击取消，状态随 `SessionDetail.feedbackByRun` 回显）「从此创建分支」，最后一条助手消息另有「重新生成」（复用最后一条用户提问与附件/技能重跑，运行中禁用）；确认卡（工具名/参数摘要或原始 JSON/同意或拒绝按钮，调用 `POST /runs/{id}/confirm`；rc.2 起同一 `confirmation.required` 事件在 `authorizationRequired=true` 时渲染「按次授权确认」卡片：标题「按次授权确认：工具」，展示操作摘要、参数摘要、参数 SHA-256、委托链文本与截止时间，按钮为「授权并执行 / 拒绝」，仍调用 `POST /runs/{id}/confirm`，由后端落定提案并签发一次性授权令牌，ADR-0104）；rc.4 澄清问题卡片（蓝边卡片：`澄清提问` 标签 + `header` 标签 + 问题文本 + 选项按钮与描述说明 + 自由文本输入；仅最近一条且其后无用户消息的澄清卡片可交互，`onClarifyAnswer` 走 `submitMessage(..., 'agent')`）；聊天主区可拖拽文件（`dragenter/dragover/drop`，显示「松开鼠标，上传附件」遮罩）上传；输入区为悬浮白底圆角输入卡（ADR-0053）：`Sender` 与上传、`@`、技能胶囊 chip、发送目标收进同一张卡片，发送按钮为主题强调色圆形按钮（运行中仍可输入，发送后进入排队），附件上传列表展示在输入卡上方；运行中已排队消息以「排队中」卡片展示在输入区上方（rc.3 显示发送人，按角色/本人决定是否可取消）。rc.3 Composer 增加 **发送目标切换**「对 Agent / 对成员」（按 用户 × 会话 记忆在 localStorage，key `plugento.chatTarget.<userId>.<sessionId>`，默认对 Agent）：对成员发送走 `POST /api/v1/sessions/{id}/chat-messages` 不建 Run；对成员模式下内容含显式 `@Agent` token（`@` 面板插入或手输精确串）时转为 `POST /runs`；`@` 提及面板列出 Agent 与同工作区成员（成员来自 `member-directory`），选成员插入 `@姓名` 文本并在 `mentions` 记录；Viewer 不渲染输入区。ADR-0059 调整（Fluent 2 模式）：空态改为动效头像（`AnimatedAgentAvatar` idle）+ 标题 + 说明 + 4 个可点开场提示（点击只填入输入框，不自动发送）；顶栏运行状态 Badge 移到标题旁，分享保留可见，分支保留「返回主线 / 采纳到主线」，清空上下文 / 压缩上下文 / 创建分支 / 记忆 / 刷新纪要收进 `⋯` 下拉菜单（清空上下文改用 `Modal.confirm` 确认）；办公/编码模式从顶栏移到输入区；输入区上传与 `@` 改为图标按钮，技能标签、办公/编码、对 Agent/对成员与发送按钮收在同一底部行，常驻提示语改为 Tooltip；侧栏「新会话」为实心强调色主按钮，顶部「退出」移入用户菜单（主题定制 + 退出登录），`Agents` 标题改「智能体」，搜索框带 `⌘K` / `Ctrl+K` 聚焦提示。
4. **产物/文件区（默认 292px，可拖拽 200–560px，窄屏 <960px 隐藏；仅当存在产出文件、交互产物或知识引用时才渲染，空态不占列，ADR-0053）**：上传附件、Agent 生成的 Artifacts，可下载（`GET /files/{id}/content`）；知识引用列表可点击打开引用来源抽屉。
   - 交互产物按 `kind` 渲染（ADR-0101）：`HTML` 走 `WidgetFrame`（`widget:message` 回传输入框）；`MCP_APP` 走 `McpAppFrame`（沙箱 iframe + `mcpAppBridge` JSON-RPC 2.0 桥：iframe load 后推送 `ui/notifications/tool-result`，处理 `ui/initialize`、`tools/list`、`tools/call`（AntD `Modal.confirm` 确认工具名/参数后调用 `/api/v1/widgets/{id}/mcp-app/tool-call`）、`ui/update-model-context`、`ui/message`（追加输入框）、`ui/open-link`（仅 http/https）；按钮带 `MCP` 标签）；`A2UI` 走 `A2uiWidget`（`GET /widgets/{id}/definition` → 懒加载 `@plugento/ui/a2ui` 的 `A2uiRenderer`，操作回传 `[A2UI 操作] ...` 文本追加输入框；按钮带 `A2UI` 标签）。

三栏可拖拽：左侧栏与聊天主区之间、聊天主区与产物区之间各有一条 `role="separator"` 分隔条，pointer 拖拽实时改宽、键盘 ←/→ 以 16px 步进、双击恢复默认；拖拽时保证中栏 ≥360px，宽度写入 `localStorage` 的 `plugento.workbench.leftPaneWidth` / `plugento.workbench.rightPaneWidth`（下次打开恢复）。

工作模式：顶栏 `Segmented`「办公模式」（默认）/「编码模式」切换写入 `localStorage` 的 `plugento.workbench.workMode`；办公模式把工具调用折叠为业务可懂的「数据改动：已生成文件「xxx」」等摘要（不暴露原始参数 JSON），编码模式保留 Codex 式原始工具名 + 可展开参数块。

办公模式的内置摘要只对完整 `BUILTIN_TOOL_TITLES` 白名单生效（`excel__*` / `excel-gateway__*` / `report-tools__format_summary` / `mock-erp__make_artifact`）；非白名单工具（含 `custom-tools__write_result` 等同名后缀碰撞）保留原始 `toolName` + 参数项名摘要，不得冒用内置步骤名。

rc.3 实时与会话事件流：打开 `/chat/:sessionId` 后订阅 `GET /api/v1/sessions/{id}/events/stream?afterId=`（`@plugento/core` 的 `streamSse` 复用 Cookie 同源 fetch 流式读取，带 `AbortSignal` 取消、断线重连并携带最后 `afterId`）；收到 `session.event`（如 `CHAT_MESSAGE`、`NOTICE`、`QUEUED_MESSAGE`）按事件 `id` 去重并入时间线，`presence.updated` 更新在场头像；被移除成员或会话被删除时服务端断开连接，前端跳回 `/` 并提示无权访问。

交互流程：登录 → 加载 `/agents`、`/skills`、最近 100 条会话并按 Agent 分组 → 新建或打开会话（打开 `/chat/:sessionId` 深链即进入；若有 `activeRunId` 自动重连其 SSE 并从 `afterSeq=0` 回放）→ 输入/选技能/传附件 → `POST /sessions/{id}/runs`（运行中发送得到 `QUEUED`，当前流结束后刷新详情并自动衔接下一条活跃 Run）→ 订阅 `GET /runs/{id}/events` SSE，按事件类型更新时间线（消息/思考/计划/工具/通知/确认卡/产物）→ `run.finished` 结束并刷新事件、引用、纪要与会话列表；用户取消或超时后失败的部分回答与错误通知仍在时间线中。切换会话会中止旧 SSE 订阅并以视图令牌丢弃过期响应。确认卡使用严格策略时必现，未确认前 Run 停留 `WAITING_CONFIRMATION`。

运行底座：Agent 卡片对 `runtimeKind !== 'NATIVE'` 的 Agent 显示「外部」标签；新建会话始终发送 `agentProfileId`（顶部「新会话」用当前 Agent，卡片上的 `+` 直接在该 Agent 下创建）；顶栏展示 `外部 Agent · 底座：<runtimeKind>`，隐藏技能标签并提示由 Docker 云端沙箱独立执行；流式回复与 ACP 工具卡片复用同一消息流/执行过程组件。

## 5. 管理端（`apps/admin`）

### 5.1 布局与导航

自建侧栏 + 顶栏布局（`Layout.Sider` 白底、`Layout.Header` 64px，`layout/AdminLayout.tsx`）；侧栏菜单**按业务域分组**，由 `app/navigation.tsx` 注册表生成：

| 分组 | 页面 key | 中文名 |
| --- | --- | --- |
| 智能体 | `agents` | Agent 市场 |
| 智能体 | `skills` | 技能市场 |
| 智能体 | `prompts` | 提示词库（ADR-0060：提示词模板、版本、变量与引用） |
| 智能体（条件显示） | `workflow` | 工作流编排（仅当能力清单含 `workflow` 时显示；rc.4 起支持条件分支步骤） |
| 运行治理（条件显示） | `eval` | 评测中心（仅当能力清单含 `eval` 时显示） |
| 能力接入 | `models` | 模型配置 |
| 能力接入 | `slots` | 槽位绑定 |
| 能力接入 | `extensions` | 插件管理 |
| 运行治理（条件显示） | `observability` | 监控大盘（仅当能力清单含 `observability` 时显示） |
| 运行治理 | `runs` | 运行记录 |
| 运行治理 | `guardrails` | 安全护栏 |
| 运行治理 | `security` | 安全事件中心（OWASP Agentic ASI01–ASI10 事件、工具指纹复核、共享记忆复核与红队评测集，ADR-0103） |
| 运行治理 | `governance` | 治理中心（ADR-0105：Agent 治理清单、治理检查项一键修复、自主等级与变更评审） |
| 运行治理 | `agent-identity` | Agent 身份（工作负载身份、按次授权策略与记录） |
| 运行治理 | `scheduled` | 定时任务 |
| 运行治理 | `jobs` | 任务中心 |
| 运行治理 | `cost` | 成本与配额 |
| 运行治理（条件显示） | `performance` | 性能与 SLO（仅当能力清单含 `observability` 时显示） |
| 运行治理 | `capacity` | 容量与背压（工作区活跃/排队上限、饱和状态与多实例锁状态，ADR-0098） |
| 工作流编排（条件显示） | 能力清单含 `workflow` 时可见：「工作流模板」面板（内置模板卡片：并行调研 / 审批后发布 / 子流程示例，含说明、步骤标签与「按模板新建」预填编辑弹窗）；工作流定义分页（ID/名称/步骤摘要/状态/更新时间/操作：编辑、运行、版本、试运行、删除）与新建/编辑弹窗（名称、说明、启用；**列表编排 / 画布编排** 切换：列表模式步骤类型 `agent`/人工审批 `approval`/条件分支 `condition`/并行步骤 `parallel`（1~8 子步骤增删改：名称/Agent/提示词、失败策略 fail/continue、超时）/子流程 `subflow`（子流程工作流下拉 + 输入模板 + 超时），步骤名称、Agent 选择、提示词模板 <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code> 与「插入提示词库片段 <code v-pre>{{> key}}</code>」下拉、条件表达式与「成立/不成立时跳转」目标（只能向后跳转或结束）、审批方式/审批人 ID/超时、Agent 超时/重试，步骤卡片头部带 `SortableList` 拖动手柄可拖拽排序（最多 10 步；重排后按原指向换算条件分支目标，不再向后的目标重置为默认下一步并提示）、添加/删除步骤；画布模式用绝对定位节点 + SVG 连线展示步骤并按条件分支连接，支持节点拖拽改位置（坐标仅存浏览器 localStorage，不落库）、拖拽空白平移、滚轮/按钮缩放与重置视图、点击节点在右侧面板直接编辑该步骤、添加节点）；「运行」弹窗输入文本与可选「关联主线会话 ID」（填后每个 Agent 步骤自动从该会话创建分支）触发；「版本」抽屉分页列出版本（版本号/名称/说明/创建人/时间/步骤摘要），支持回滚到指定版本（追加新版本）；「试运行」弹窗输入文本调用 dry-run 展示每步渲染提示词/条件/说明；运行记录分页每 4 秒自动刷新（子流程子运行带「子流程」标签）并在详情抽屉支持「步骤列表 / 画布回放」切换：列表展示步骤状态/提示词/子会话与子运行号/步骤输出/错误、并行步骤子步骤结果（名称/状态/子会话/子运行号/输出/错误）、子流程目标与子流程运行号，等待审批的 approval 步骤展示审批方式（会签/或签）、超时、待审批人与审批记录（通过/拒绝/转交/超时自动拒绝与意见），并提供「通过并继续 / 拒绝」（可填审批意见 ≤500 字）与「转交」（目标用户 ID + 转交说明），未终态运行可取消；画布回放按步骤状态着色（完成绿/失败红/待审批黄/运行中蓝/取消灰），点击节点查看输出/错误/审批信息/子运行号并保留审批操作 | `ListPanel` + `PagedTable` + `Modal` + `Drawer` + `Select` + `Segmented` + `InputNumber` + `Tag` + `Input.TextArea` + `SortableList` + 自定义 `WorkflowCanvas`（SVG + 绝对定位，无新增依赖） |
| 运行治理 | `webhooks` | Webhook 触发器 |
| 运行治理 | `usage` | 用量统计 |
| 运行治理 | `logs` | 操作日志 |
| 智能体 | `knowledge` | 知识库（仅能力清单含 `knowledge` 时显示） |
| 组织管理 | `members` | 成员管理 |
| 组织管理（条件显示） | `org` | 组织治理（仅当能力清单含 `org` 时显示） |
| 组织管理 | `acl` | 权限治理 |
| 组织管理 | `access` | 企业接入 |
| 组织管理 | `settings` | 系统设置 |
| 能力接入（条件显示） | `gateway` | 路由网关（仅当能力清单含 `model-gateway` 时出现在导航中；页面复用 `@plugento/gateway-admin`） |
| 能力接入（条件显示） | `mcp-gateway` | MCP 网关（仅当能力清单含 `mcp-gateway` 时出现在导航中，与路由网关同级） |
| 能力接入（条件显示） | `mcp-registry` | MCP 发现（仅当能力清单含 `mcp-gateway` 时出现在导航中；ADR-0102） |
| 能力接入（条件显示） | `external` | 运行底座（仅当外部 Agent 模块开启时出现在导航中） |
| 能力接入（条件显示） | `a2a` | A2A 互操作（仅当能力清单含 `a2a` 时显示：出站 Agent Card/暴露目标/任务、入站远程 A2A Agent 登记，ADR-0099） |

顶部展示当前页面标题/说明、管理员身份与退出；未登录展示 `LoginShell`（左侧品牌与控制台能力介绍、右侧管理员登录表单）。顶栏内容与页面主体同宽居中（`max-width: 1480px`，左右 24px 内边距）；主体背景 `#f5f7fb`，页面统一采用白底面板/卡片。

### 5.2 页面清单

| 页面 | 核心内容 | 组件要点 |
| --- | --- | --- |
| Agent 市场 | 工作区 Agent 卡片网格（默认/分类标签、描述、共享额度（5 小时/周/月 M 或「不限」）、用户默认额度（5 小时/周/月 M 或「不限」）、技能组合、可用插件标签、可用知识库标签（知识库能力开启且为自建 Agent 时）、提示词预览、编辑/用户额度/版本/设为默认/删除）；「版本与发布」抽屉（`AgentVersionDrawer`）：顶部状态栏（已发布版本/最新版本/灰度版本与比例、关闭灰度）、版本历史表（版本号 + 已发布/灰度标签、变更说明、创建时间、发布/灰度/快照/回滚/对比最新操作）、版本对比选择器（from → to 字段差异表，提示词等长文本截断展示）、快照 JSON 查看（`JsonView`）、发布弹窗（可选绑定当前 Agent 的评测集作为门禁，显示最新/已发布版本）、灰度弹窗（版本下拉 + 0~100% 比例）；5 个官方模板卡片安装；新建/编辑为右侧抽屉三步向导：①基本信息（图标预览为 64px 动效头像，可上传图片或 emoji 作为静态回退图标、动效头像外观（形状/颜色/材质/表情下拉 + 恢复默认，实时更新图标处预览）、名称、分类、运行底座、简介）→ ②能力配置（绑定技能多选、可用插件多选、可用知识库多选（知识库能力开启时展示，默认选中全部启用知识库，不选表示不使用知识库）、系统提示词（「自定义编写 / 引用提示词模板」来源切换：引用时选择模板、版本策略（跟随线上/固定版本）、变量值并可预览渲染）；外部底座仅提示说明）+「Token 限额」分组（全站共享额度与每用户默认额度，各含 5 小时/周/月 M 输入，留空或 0 表示不限）→ ③确认发布（信息摘要含共享/用户默认 Token 限额、可用插件、可用知识库、设为默认/启用），分步校验、可返回上一步；「用户额度」弹窗：按用户设置 5 小时/周/月覆盖额度（留空继承默认，可提额或降额）、编辑/删除覆盖，展示当前用户默认额度 | `SectionHead` 区块标题 + 计数胶囊、`AnimatedAgentAvatar`、等高 `Card` 网格（底部操作对齐）、`Drawer` + `Steps` 分步表单、InputNumber（限额 M）、Modal + Form + Table（用户额度覆盖）、Upload 图标（≤1MB，magic 校验） |
| 技能市场 | 工作区技能卡片（来源标签：插件/本地/模板/导入、信任标签：官方信任/本地信任/社区导入 · 未验证、启停、Key、说明、license/compatibility/allowed-tools 标签与提示词预览、编辑/导出 SKILL.md 包/删除或只读提示）+ 统一分页条；「导入 SKILL.md」弹窗（单文件 / 目录 / zip 三选一，导入后提示 warnings 与被忽略文件）；5 个技能模板卡片（已安装/可安装、一键安装） | `SectionHead`、等高卡片网格、`plugento-card-pagination` 分页条（总数 + 每页条数 + 分页器）、`ModalForm`、`Modal` + `Segmented` + `Upload` |
| 提示词库（ADR-0060） | 顶部「新建提示词」；关键词搜索（名称/Key/内容/标签）+ 分类筛选 + 统一分页；模板卡片（分类、线上 vN/草稿 vN 标签、Key、标签、内容预览、变量 <code v-pre>{{name}}</code> 芯片、编辑/版本/引用/删除）；内置模板区（5 个，一键导入/已导入）；**编辑抽屉**：Key（新建必填，创建后不可改）/名称/分类/说明/标签、提示词内容（等宽文本域 + 「插入片段引用 <code v-pre>{{> key}}</code>」下拉 + 「从内容识别变量」）、内置变量提示、变量定义列表（变量名/显示名/默认值/说明/必填开关/删除）、变更说明；右侧「试渲染」面板：按变量填示例值后防抖调用 `/preview` 展示渲染结果与未解析占位符；**版本抽屉**：线上/草稿标签、版本列表（变更说明、时间、查看、对比草稿行级 diff（+新增/-删除着色）、发布、恢复为草稿）；**引用弹窗**：按 `AGENT/SCHEDULED_TASK/WEBHOOK/WORKFLOW/PROMPT_TEMPLATE` 展示引用方与固定版本/跟随线上 | `SectionHead` + 计数胶囊、`plugento-market-card` 卡片网格、`Drawer`、`Modal`、`Select mode="tags"`、`Segmented`、`Switch`、`Popconfirm`、`plugento-card-pagination` |
| 知识库（条件显示） | 能力清单含 `knowledge` 时可见（由「系统设置」`features.knowledge` 运行时开关控制）：知识库表格（统一分页：名称/Key/说明/启停/管理文档/删除）与「测试 Embedding」「Embedding 配置」入口；选中知识库后展示文档表格（统一分页：状态 READY/READY_LEXICAL/FAILED、分块数、错误、分块/重建索引/删除）与「重建全部」、上传、召回测试输入框+命中片段列表；切换知识库时清空旧文档、检索结果并关闭分块抽屉；分块预览抽屉展示序号/锚点/是否向量化/token 数/正文；Embedding 弹窗（name/baseUrl/model/dimensions/apiKey 只写不回显） | `ListPanel` + `PagedTable` + `Upload` + `ModalForm` + `Drawer` + `List`；长期记忆面板（标题/内容/共享或个人/新增/删除，共享仅 ADMIN）；工作台运行完成后在右侧「产出文件」下方显示「知识引用」列表（rank、文档名·锚点、片段摘要，可点击打开引用来源抽屉） |
| 模型配置 | 模型分页、新增/编辑/删除、默认标识、上下文窗口（tokens，默认 128000）、`hasApiKey`（密钥不回显）；新增/编辑模型弹窗的「模型」字段右侧有「获取模型」按钮：按当前 Base URL + API Key 调用后端 `POST /api/v1/llm-profiles/models`，在弹窗中搜索/点选模型并回填 | `ListPanel`（标题/提示/右侧「新增模型」）+ `PagedTable` + `ModalForm` + `LlmModelPickerField`（`ProFormDependency` + 选择弹窗）+ `ProFormDigit`（上下文窗口） |
| 槽位绑定 | 14 个槽位按作用域分 2 组卡片展示：**Agent 运行能力**（HARNESS / CONTEXT / POLICY / TRIGGER，作用于自建 NATIVE Agent 的运行链路）与**平台基础设施**（MODEL_PROVIDER / TOOL_PROVIDER / MCP_HOST / CHANNEL / EXECUTOR / FILE_STORAGE / IDENTITY / EXTENSION_SOURCE / UI / TELEMETRY，全平台共用）；卡片显示说明、当前实现与「可切换 / 仅内置实现」标签，仅登记多个实现的槽位显示可点击的「切换为」选项按钮（当前项高亮禁用），单实现槽位只读；顶部提示切换仅对当前工作区生效并持久化保存（未绑定工作区沿用平台默认实现），Agent 级配置在「Agent 市场」维护 | `SectionHead` 分组标题 + 作用域说明、等高 `Card`、可点击选项按钮（不使用拖拽） |
| 插件管理 | 仅展示**工具插件**（`kind=TOOL_PLUGIN` 且非 builtin）；卡片网格显示图标、名称、版本、启停状态、简介、接入方式标签（`网关接入 · serverRef` / `本地进程`）、运行隔离标签（按工作区隔离 / 全局共享）、可信等级中文标签（官方内置 / 已验证 / 社区）；卡片操作：配置 / 日志 / 版本 / 卸载（仅 `removable`）与启用 / 停用；「插件设置」弹窗可选择运行隔离模式（默认「按工作区隔离」；全局共享时提示只使用一份全局配置）并编辑扩展配置项；右上「从 MCP 网关接入」（能力 `mcp-gateway` 时显示：选择网关 Server / 开放工具 / 可信等级自动生成并安装清单）与「上传插件包 zip」（≤20MB）；无插件时显示空态 | `SectionHead`（计数胶囊 + 说明）+ 等高 `Card` 网格（`plugento-market-card`）、Upload、Modal + Form、插件设置 Modal、日志 Drawer、版本历史 Modal |

| 监控大盘（条件显示） | 能力清单含 `observability` 时可见：深蓝大屏样式，顶部标题 + LIVE 标识 + 最近更新时间 + 5/15/60 分钟窗口切换 + 刷新/运行记录按钮；KPI 6 卡（活跃 Run、成功率、平均耗时、Token 消耗、LLM 调用、工具调用，含等待确认/错误数/P95 等辅助信息）；3 张 ECharts 折线图（运行趋势 完成/失败/取消、Token 消耗 Prompt/Completion、模型与工具调用及错误）+ 工具调用 Top CSS 条形排行（红色表示有失败，悬停显示平均耗时）；最近运行表（Run/状态/耗时/Tokens/开始时间/错误，点击跳 `/runs?runId=` 打开追踪抽屉）；追踪管线面板（传输队列、采样率、已入队/已写入/丢弃/采样丢弃/写入失败批次、Trace 存储可用性、管道正常/降级徽标）；按 Agent 分组表（Run/成功率/单次 Prompt Token/平均耗时/异常数/异常占比，ADR-0089）；每 3 秒轮询（页面不可见时暂停） | 自定义 `.plugento-obs-*` 深蓝大屏样式 + ECharts 6 按需折线图（`echarts/core`）+ 自定义表格/条形排行；KPI 数字 `tabular-nums`，遵守 `prefers-reduced-motion` |
| 治理中心（ADR-0105） | 运行治理分组聚合页：顶部 4 个统计卡（Agent 总数与已建档、待修复检查项、高风险与逾期未评审、待处理变更评审）；检查项 / 自主等级 / 风险等级分布标签（点击检查项筛选）；筛选区（关键字、风险等级、自主等级、治理检查项）；`PagedTable` 治理清单列：Agent（名称/分类/启停/运行底座）、负责人、风险/自主等级标签、发布/最新/灰度版本、关联边界标签（插件收窄或全部、知识库收窄或全部、配额已设或未设、成本预算数、评测集数与最近评测状态）、最近评审（时间/距今天数/周期/逾期标签）、近 7 天异常数与最近异常 Tooltip、可点击的治理检查项标签（一键修复：本页抽屉或跳转 Agent 额度/编辑、成本页新建 Agent 预算、评测页新建评测集预选 Agent）、治理档案抽屉（聚合详情 + 治理档案表单（负责人/风险等级/自主等级/评审周期）+ 记录评审 + 检查项「去修复」+ 变更评审单列表（应用/驳回）+ 提交变更评审弹窗（选择含审批步骤的工作流与拟变更字段））；`AgentsPage`/`CostPage`/`EvalPage` 消费 `agentId/focus`、`scope/targetId`、`agentId` query 参数自动打开对应修复入口（ADR-0105） | `ListPanel` + `PagedTable` + `Drawer` + `Form` + `Modal` + `Descriptions` + `Tag` + `Tooltip` + `Popconfirm` + 自定义 `.plugento-gov-*` 样式；工作台确认卡在 `requiredApprovals=2` 时展示「高风险操作需两位不同管理员先后确认（1/2、2/2）」，第一位审批人完成第一步后按钮禁用并提示由另一位管理员确认 |
| 运行记录 | 顶部反馈统计卡片（有帮助/没帮助/好评率）；运行列表分页（Run/会话/状态+异常徽标/反馈/Prompt tokens/Completion tokens/开始时间/错误/操作），支持「扫描异常」与「仅看异常」开关（开启后切到异常分页：Run/严重度/规则/摘要/Prompt tokens/检出时间/详情/生成用例）；点击「详情」打开运行详情抽屉：基础信息 + Tabs「步骤（瀑布图 + 时间线）」「事件」「异常（严重度 + 规则中文名 + 摘要 + 证据 JSON + 生成评测用例按钮）」「审计日志」；「生成评测用例」弹窗选择评测集并预填名称/输入/预期/匹配方式（ADR-0089） | `PagedTable`（运行列表 / 异常列表）+ `Switch` + `Drawer` + `Tabs` + `JsonView` + `AnomalyEvalModal`（`Modal` + `Form` + `Select` + `Input.TextArea`） |
| 任务中心 | 运行治理分组统一后台任务页：顶部 6 个汇总卡（任务总数/待执行/执行中/失败待重试/死信/成功与已排程）；来源筛选（系统任务/定时任务/出站 Webhook/推送投递/评测运行/工作流运行）与状态筛选 + 刷新；统一 `PagedTable`（来源、任务名+类型、状态、尝试次数、幂等键、最近错误、下次重试/排程、更新时间、操作：重试/重跑/立即执行，仅可重试行显示并 Popconfirm 确认）；每 8 秒可见时自动刷新；提交后提示新 key（ADR-0091） | `ListPanel` + `PagedTable` + `Select` + `Popconfirm` + `Tag` + `Tooltip` + 自定义 `.plugento-job-summary*` 样式 |
| 安全护栏 | 运行治理分组安全护栏策略页：策略分页表（名称/类型/匹配内容/动作/作用域/启用/更新时间/操作）与新建/编辑弹窗（名称、类型 KEYWORD/REGEX、匹配内容、动作 BLOCK/REDACT、作用域 INPUT/OUTPUT/TOOL/ALL、启用）；底部提示系统设置「安全护栏与 DLP」分组（总开关、PII 脱敏、不可信边界）配置位置；删除带确认（ADR-0092） | `ListPanel` + `PagedTable` + `Modal` + `Form` + `Select` + `Input.TextArea` + `Switch` + `Popconfirm` + `Tag` |
| 安全事件中心（ADR-0103） | 运行治理分组：顶部 10 张 OWASP ASI01–ASI10 概览卡（编码/中文名/总数与待处理数，点击筛选事件）；Tabs：①安全事件（ASI/严重级别/状态筛选 + 分页：时间/OWASP/类型/级别/事件/关联/状态/操作：确认、标记处理）；②工具指纹复核（状态筛选、同步工具指纹、分页：工具名/扩展/状态/当前指纹/检测与复核时间/操作：详情抽屉对比可信与当前描述/Schema、通过、拒绝）；③共享记忆复核（状态筛选、分页：时间/变更/标题/内容/来源/状态/操作：通过、拒绝）；④红队评测集（选择 Agent、导入内置 7 条用例评测集并列出用例、详情与「一键回归」）；底部提示系统设置「Agentic 安全 2.0」分组配置位置 | `Alert` + 自定义 `.plugento-sec-*` 概览卡样式 + `Tabs` + `ListPanel` + `PagedTable` + `Select` + `Popconfirm` + `Tag` + `Drawer` + `Descriptions` |
| Agent 身份 | 运行治理分组「Agent 身份与按次授权」页（路由 `agent-identity`，ADR-0104），三个标签页：① 工作负载身份（主体、kid 可复制、算法、状态 ACTIVE/已轮换/已撤销、最近使用、创建时间；「生成身份」弹窗选择 Agent 或外部工具名称；轮换 / 撤销 Popconfirm）；② 按次授权策略（名称、工具匹配模式、适用 Agent、启用；新建/编辑弹窗：名称、工具匹配模式、适用 Agent（所有 Agent 或指定 Agent）、启用）；③ 按次授权记录（ID、工具、操作摘要、参数摘要、委托链「人 → 会话 → Agent → 工具」、状态、一次性令牌前缀、创建与决定/消费时间、按状态筛选）。页面底部提示 `/.well-known/agent-jwks.json`、`/.well-known/agent-identity.json` 与系统设置「Agent 身份与按次授权」分组（`agentIdentity.signOutbound/perCallEnabled/proposalTimeoutSeconds/aauthCompat`，默认关闭） | `Tabs` + `ListPanel` + `PagedTable` + `Modal` + `Form` + `Select` + `Input` + `Switch` + `Popconfirm` + `Tag` + `Typography` |
| 成本与配额 | 运行治理分组成本治理页：顶部 5 个汇总卡（估算总费用/请求数/Prompt/Completion/Cached Tokens）；成本报表（最近 7/30/90 天，按模型/Agent/用户三张归因表）；成本预算（预算状态表：范围/对象/周期/已用限额/使用率/超限标签/统计周期 + 预算配置表编辑/删除 + 新建/编辑弹窗：范围 WORKSPACE/AGENT/USER、目标 ID、每日/每月、限额、启用）；模型单价（分页表 + 新建/编辑弹窗：模型模式通配符、输入/输出/缓存输入每百万 tokens 价格、币种、启用）；用量统计页新增 Cached tokens/费用列与缓存 Token/估算费用汇总卡（ADR-0093） | `ListPanel` + `PagedTable` + `Table` + `Modal` + `Form` + `Select` + `InputNumber` + `Popconfirm` + `Tag` + 自定义 `.plugento-cost-*` 样式 |
| 容量与背压 | 运行治理「容量与背压」页（10 秒自动刷新）：背压开启/未开启、活跃已饱和、排队已饱和、多实例分布式锁标签；活跃 Run 卡（PENDING/RUNNING/WAITING_CONFIRMATION 计数 / 上限、进度条、各状态细分）、排队 Run 卡（QUEUED / 上限或不限、进度条）、本实例拒绝计数卡（并发超限 / 排队超限、统计时间）；说明面板（背压 429 语义、调度原子 claim 与 `PLUGENTO_CLUSTER_REDIS_URL` 命名锁）；阈值与开关在「系统设置 · 容量与背压」分组（`capacity.backpressureEnabled` / `maxActiveRunsPerWorkspace` / `maxQueuedRunsPerWorkspace`）调整（ADR-0098） | `ListPanel` + 自定义 `.plugento-cap-*` 卡片/进度条样式 + `Tag` + `Button` + `ReloadOutlined` |
| 性能与 SLO | 运行治理分组性能面板：窗口选择（15 分钟/1 小时/6 小时/24 小时）+ 刷新 + 5 秒自动轮询；5 个汇总卡（Run 样本/成功率/失败率、Run 耗时 P50/P95/P99、TTFT P95/P50、单次 Prompt/Cached/Completion 均值与前缀缓存命中率、LLM/工具耗时分解）；SLO 判定卡片 4 项（Run 端到端 P95、失败率、TTFT P95、最差模型 P95，超阈值红底 Tag）；按模型表（请求数/P50/P95/P99/平均 TTFT/Prompt/Cached/缓存命中率）与按 Agent 表（Run 数/成功率/P50/P95/P99/平均 TTFT/Prompt/Cached）；用量统计页新增 TTFT (ms) 列（ADR-0094） | `ListPanel` + `Table` + `Select` + `Tag` + 自定义 `.plugento-perf-*` 样式 |
| 定时任务 | 定时触发器分页：名称、会话、cron 表达式、状态、下次执行、上次执行、错误；新建/编辑弹窗（名称、会话 ID、cron 表达式、提示词模板（可选，跟随线上版本 + 变量值）或文本提示词、结果推送渠道（可选：企业微信/钉钉/飞书）+ 推送渠道 Key + 推送目标（须同时填写，清空即关闭推送）、启用）与启停/删除；右上「推送记录」抽屉展示主动推送投递分页（时间/来源/渠道与目标/状态/尝试次数/最近错误）并支持行内「重试」（新建投递并同步返回结果）；勾选行后 `BulkActionBar` 提供批量启用/停用/删除（ADR-0059） | `ListPanel` + `PagedTable`（`rowSelection`）+ `BulkActionBar` + `ModalForm` |
| Webhook 触发器 | 分页：名称、tokenPrefix、会话、限流（单触发器覆盖或「跟随平台设置」）、启用、最近触发时间、最近错误；新建/编辑 ModalForm（名称、会话 ID、提示词模板（可选，跟随线上版本 + 变量值）或文本提示词、限流（次/分钟，留空跟随平台设置，0 关闭，0~600）、启用）成功后仅一次显示 token；启停/删除；勾选行后 `BulkActionBar` 提供批量启用/停用/删除（ADR-0059） | `ListPanel` + `PagedTable`（`rowSelection`）+ `BulkActionBar` + `ModalForm` |
| 用量统计 | 顶部 4 个统计卡（模型调用次数、Prompt Tokens、Completion Tokens、平均耗时 ms，千分位格式化，图标 + 24px 数值）；明细分页（Token 列右对齐） | `plugento-stat-grid`/`plugento-stat-card`、`ListPanel` + `PagedTable` |
| 操作日志 | 统一审计分页：动作中文筛选、关键字、成功/失败、重置筛选；**按当前筛选导出**（格式 XLSX/CSV/JSON 下拉 + 「导出（当前筛选）」按钮，浏览器下载附件，导出只含已脱敏记录并记 `audit.export` 审计）；列含时间/操作人/动作/目标/请求/结果/IP/错误信息/详情；**查看**详情抽屉（请求 JSON 脱敏、变更前后 diff、错误、UA）；审计详情中可“查看运行追踪”互链 | `ListPanel`（`filters` 行内筛选）+ `PagedTable`（长文本省略 + tooltip）+ Drawer、Descriptions、`<pre>` |
| 成员管理 | 成员分页、新增（用户名/密码≥8/显示名/角色）、移除；勾选行后 `BulkActionBar` 提供批量移除（ADR-0059） | `ListPanel`（右侧「新增成员」）+ `PagedTable`（`rowSelection`）+ `BulkActionBar` + `ModalForm` |
| 企业接入 | 共五个区块：⓪「OAuth 应用（client_credentials）」表格（名称、Client ID 可复制、Secret 前缀、Scopes 标签、启停开关、最近使用、编辑/删除；新增弹窗名/Scopes 多选/启用；创建后弹窗一次性展示 Client ID 与 Client Secret 并提示令牌端点，可复制）；⓪「应用级 API Key」表格（名称、Key 前缀、绑定 Agent、Scopes、启停开关、有效期至、编辑/删除；弹窗名称/绑定 Agent 选择（不绑定=0）/Scopes/有效期天数/启用；创建后弹窗一次性展示明文 `pak_...`）；⓪「网页嵌入应用（Chat SDK）」表格（名称、Public Key 可复制、绑定 Agent、标题、允许来源或「仅同源」、启停开关、嵌入代码/编辑/删除；弹窗名称/绑定 Agent/标题/允许来源每行一个/启用；创建后与行内「嵌入代码」弹窗展示 Public Key、`<script src=".../widget.js">` 嵌入脚本与独立 `/page` 地址，均可复制）；以下为原两个区块：①身份提供方表格（名称、Provider Key、类型 OIDC/企业微信、配置摘要、启用状态、回调路径可复制、编辑/删除；新增/编辑弹窗按类型切换字段：OIDC issuer/clientId/scopes/secret；企业微信 corpId/agentId/apiBase/authorizeEndpoint/secret；允许邮箱域名、自动开通成员、启用）；②企业微信渠道表格（名称、Channel Key、复用的企业微信应用、默认 Agent、状态、回调路径可复制、编辑/删除；弹窗含 channelKey/providerId/defaultAgentProfileId/callbackToken/encodingAesKey/启用，密钥只写不回显；功能开关 `features.wecom-channel` 关闭时列表为空/接口 404） | `Flex` + 两张 `ListPanel` + `Table` + `ModalForm` + `ProFormDependency` |
| 系统设置 | 按分组展示平台运行设置：**功能开关**（运行监控与可观测、知识库与记忆、企业微信渠道、代码执行、工作流编排、钉钉/飞书渠道、组织治理、评测中心、意图与澄清）、**知识库与记忆**（检索 TopK、注入片段上限、分块最大字符数/重叠、文档大小上限、会话摘要阈值/保留最近消息数/记忆注入上限/自动摘要）、**触发与渠道**（Webhook 限流、企业微信确认超时）、**渐进披露**（rc.3：`tools.progressive` 工具渐进披露开关、`skills.progressive` 技能渐进披露开关、`tools.catalogMaxTokens` 工具目录 token 上限，说明仅影响自建 NATIVE Agent，默认关闭）、**意图与澄清**（v2-A/B/C 已落地，rc.4，默认关闭，ADR-0044：`features.intent` 意图与澄清模块开关、`intent.clarify` 是否提供 `ask_user_question` 内联澄清工具与澄清指引、`intent.maxClarifyQuestions` 单次调用最多问题数、`intent.shadow` LLM 影子信号仅写 Trace、`intent.fastPath` 规则快路提示、`intent.embeddingRoute` Embedding 路由提示；工作台为 `ask_user_question` 工具调用渲染问题卡片与选项按钮）；每项显示中文标签、key、说明、默认值与「默认值 / 管理端覆盖」标签，按类型渲染 Switch 或 InputNumber；每组「恢复默认」「保存本组」，保存/恢复后刷新能力清单驱动菜单显隐 | `Flex` + `ListPanel` + `Switch` + `InputNumber` + `Tag`；数据来自 `GET/PUT /api/v1/admin/settings` 与 `POST /api/v1/admin/settings/reset` |
| 路由网关（条件显示） | 能力清单含 `model-gateway` 时可见：顶部内部子导航（流转图 / Provider 与 Key / 模型路由 / 客户端 Key / 请求日志）+ 对应页面；无独立登录，复用 Plugento 管理端 JWT，经 `/api/v1/admin/gateway/**` 代理到内网 Go 网关 | `@plugento/gateway-admin` 的 `GatewayAdminPanel` + `GatewayClientProvider`（`baseUrl=/api/v1/admin/gateway`）；菜单显隐由 `GET /api/v1/capabilities` 的 `model-gateway` 能力决定 |
| MCP 网关（条件显示） | 能力清单含 `mcp-gateway` 时可见：顶部「实时流转」SVG（Plugento Agent → MCP 网关 → MCP Server 节点，进行中/成功/失败三色流动虚线与光点，完成/失败保留 9s；Server 节点显示调用中/完成耗时/产物数/失败原因；SSE 断线重连）+ MCP Server 卡片网格（名称/transport/serverRef、URL 或命令、超时、工具标签、密钥 key、最近错误、启停状态；操作：查看工具（N）/刷新工具/工作区凭据/OAuth-OBO/编辑/删除；卡片显示「熔断中」「OAuth · flow」标签；「工作区凭据」弹窗保存/清除工作区密钥覆盖；「OAuth/OBO」弹窗配置流量模式（client_credentials/token_exchange/obo）、Token URL、Client ID/Secret、Scope/Audience 与 obo 用户 ID 参数；「查看工具」抽屉按工具展示名称、只读/写操作/破坏性标签、描述与可展开入参 Schema，每个工具带「试调用」弹窗（JSON 参数 + 可选工作区 ID / 用户 ID / 用户令牌 userToken，展示成功/工具错误/请求失败、返回内容、structuredContent 与产物））+「登记 MCP Server」弹窗（http：URL/请求头/密钥请求头；stdio：命令每行一个参数/工作目录/环境变量/密钥环境变量；超时/启用；secret 只写不回显）+ 工具调用日志分页（时间/Server/工具/状态/耗时/运行 + 「追踪」跳转 Plugento 运行记录详情/错误，支持按 runId/toolCallId 筛选，随调用完成自动刷新）；无独立登录，经 `/api/v1/admin/mcp-gateway/**` 代理到内网 Go MCP 网关（`/stream` SSE 透传）；卡片显示信任标签（官方信任/社区 · 未验证/本地）与来源（Registry 全名 + 版本）；「登记 MCP Server」弹窗支持从「MCP 发现」页或 Server Card 预填（外部条目 warning 提示不可信、管理员核对并补凭据后确认登记，提交 `source/trustLevel/sourceName/sourceVersion`）；页面下方「MCP Apps · UI 资源审查」卡片（`McpAppsPanel`，ADR-0101）：按 Server 选择并「拉取 / 刷新 UI 资源」→ `POST /api/v1/admin/mcp-apps/resources/refresh`，`PagedTable` 列 Server / UI 资源（名称+uri）/ 类型大小摘要 / 启停 Switch+Tag / 更新时间 / 「审查 HTML」抽屉（等宽文本查看原始 HTML，不在管理端执行） | `SectionHead`、`plugento-market-card` 卡片网格、Modal + Form、`PagedTable`、Card + Drawer + Switch；菜单显隐由 `GET /api/v1/capabilities` 的 `mcp-gateway` 能力决定 |
| MCP 发现（条件显示） | 能力清单含 `mcp-gateway` 时可见（ADR-0102）：关键词搜索官方 MCP Registry（`Input.Search` + 每页条数 10/20/50 + 加载更多）、降级/不可用提示；条目卡片（名称、信任标签 官方信任/社区 · 未验证、版本、Registry ID、描述、传输方式与 URL/命令、需配置项（密钥标注）、仓库链接、更新时间、「预填到 MCP 网关登记」按钮 → 跳转 MCP 网关并打开预填登记弹窗）；「导入 Server Card JSON」弹窗（前端解析 `serverInfo`+`transport.url` / `remotes` / `packages`，按本地未验证预填）；「Plugento 知识库 MCP Server Card」区块（生成知识库 MCP 端点 Server Card JSON，`JsonView` 展示 + 复制/下载，不含凭据） | `SectionHead`、`plugento-market-card` 卡片网格、`Alert`、`Modal` + `Input.TextArea`、`JsonView`、`Tag` |
| 运行底座（条件显示） | 模块开启时可见：运行底座分页（名称/Key、协议与沙箱、权限档、命令/镜像、状态、编辑/删除）；新增/编辑底座弹窗（底座 Key/名称/图标/分类/简介/Docker 容器内启动命令/沙箱模式（来自 `/status.sandboxModes`，默认 DOCKER，配置 OpenSandbox 后可选择 OPENSANDBOX）/沙箱镜像/权限档/env/secretEnv/启用） | `ListPanel` + `PagedTable` + `ModalForm`；菜单显隐由 `GET /api/v1/capabilities` 的 `external-agents` 能力决定；仅能力存在时加载运行底座与 `/status` |

### 5.2.1 rc.4 扩展页面（沿用白蓝企业风，只从 `@plugento/ui` 导入）

- **工作流条件分支**：「工作流编排」编辑弹窗步骤类型新增「条件分支」（表达式输入框 + 成立/不成立跳转选择：后续步骤号或「结束」）；运行详情展示条件结果与被跳过步骤（状态 CANCELLED / 条件分支跳过）。
- **开放平台（ADR-0085）**：管理端「企业接入」页新增 OAuth 应用、应用级 API Key、网页嵌入应用三个管理区块（`OpenPlatformSection`：`ListPanel` + `Table` + `ModalForm` + `Modal` + `Switch` + `Popconfirm` + `Tag`，创建凭据一次性弹窗可复制）；嵌入静态示例页 `docs/embed-example.html` 演示将 `widget.js` 挂到第三方页面（右下角悬浮按钮 + iframe 聊天）。原始内容注入防护：聊天页用 `textContent` 渲染消息，页面 CSP `default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors *`。
- **工作流 2.0 可视化编排（ADR-0084）**：「工作流编排」页新增模板面板、版本抽屉、试运行弹窗与「画布编排 / 画布回放」视图（`frontend/apps/admin/src/features/workflow/WorkflowCanvas.tsx`，绝对定位节点 + SVG 连线 + 平移缩放，样式在 `workflow.css`，连线与默认布局纯函数在 `canvas.ts` 并有 vitest 覆盖；节点位置仅保存在浏览器 localStorage）；步骤编辑器支持 `parallel` 子步骤列表与 `subflow` 工作流/输入模板；运行详情画布按步骤状态着色并可点击节点查看详情。
- **钉钉 / 飞书渠道**：「企业接入」页在能力含 `im-channel` 时展示「钉钉 / 飞书渠道」区：类型 Tag、名称、Channel Key、配置摘要（appId · apiBaseUrl）、状态、回调路径（可复制）与新增/编辑/删除弹窗（选择钉钉/飞书、密钥只写不回显）；回调路径为 `/api/v1/channels/{type}/{channelKey}/callback`。
- **组织治理**：组织管理分组新增「组织治理」页：组织单元表格（名称/外部 ID/上级/成员数/添加成员/删除）、SCIM 令牌表格（令牌前缀、创建弹窗一次性展示 rawToken）、策略模板表格（设置项 JSON、创建、应用到工作区、删除）。
- **评测中心**：运行治理分组「评测中心」页：评测集表格（绑定的 Agent、用例数、操作：用例抽屉/导出 JSON/运行评测/删除）；用例抽屉内增删用例（输入/期望或 LLM Judge 评分标准/匹配方式 CONTAINS/NOT_CONTAINS/EXACT/REGEX/LLM_JUDGE；ADR-0106 增期望工具集合（逗号分隔）、脚本化多轮用户消息（每行一轮）与模拟环境 JSON（mock 工具/HTTP 响应），列表显示期望工具标签、轮数与 mock 标记）、导出 JSON 与导入 JSON 弹窗（粘贴导出文件或 {cases:[...]}，服务端逐条校验）；评测运行表格（通过率、平均耗时、P95 耗时、平均 TTFT、成本、工具准确率、平均步骤、冗余调用/无效工具率、每 4 秒自动刷新）与结果抽屉（含 P95/TTFT/成本、轨迹指标与逐用例结果：轨迹摘要列含步骤/准确率/首次成功步/轨迹未达标）；新增「在线抽样评测」面板（启用开关、采样比例 0~100%、评分标准 Rubric 与保存；立即扫描近 60 分钟；样本表：Run/状态/裁判结论/输入输出（脱敏）/Tokens/标注 #id/抽样时间，可按状态筛选，每 5 秒刷新）、「A/B 实验」面板（新建实验弹窗：名称/评测集/变体 A/B 名称、基准 Agent、系统提示词覆盖、模型 Profile ID 覆盖；表格：状态/胜率（A/B/平）/成本差（A-B）/操作详情与删除；详情抽屉）与「坏例标注队列」面板（标题/来源/状态/标签/备注/操作：认领/解决/忽略/删除 + 新建标注弹窗：来源类型 RUN/EVAL_RESULT/ONLINE_SAMPLE、来源 ID、标题、输入、实际输出、备注、标签）（ADR-0095 / ADR-0106）；Agent 市场「版本与发布」抽屉发布弹窗增加可选轨迹门禁阈值（最低工具准确率 0~1、最大无效工具率 0~1、最大平均步骤）（ADR-0106）。
- **知识库企业连接器**：知识库文档源登记行新增连接器类型选择（http-json / Confluence / 飞书云文档）、按类型提示的配置 JSON 与凭据 JSON 密码输入框；文档源列表展示 `configuredSecrets` 字段名（不显示值）与 SYNCED/ERROR 状态。
- **知识库 v2（ADR-0061）**：管理端知识库页选中知识库后按四个分区（Tabs）展示——「文档」（上传支持 pptx / 图片 / 音频，重复内容提示已跳过，文档列展示向量模型与「需重建」标记、标签编辑、原文下载、分块抽屉展示父段 + 子块 + 标题路径，嵌入模型变更时顶部 Alert 一键重建）、「文档源」（类型化表单：http-json / Confluence / 飞书云文档 / 网页·Sitemap，按类型展示对应配置与凭据字段；同步周期下拉 仅手动/每小时/每天/每周；列表展示周期与下次同步时间，含「记录」「编辑」「同步」「删除」）、「检索调试」（问题 + 临时模式 + topK → 展示模式/多跳轮数/候选/判断/耗时、查询变体与扩展词、候选表：词名次 / 向量名次 / 融合分 / 判断分 / 是否注入）、「评测与缺口」（评测集下拉、新建/删除、运行并展示 Top1/Recall/MRR 与逐用例结果、运行历史表（模式/用例/Top1/Recall/MRR）；知识缺口近 7/30 天无命中问题表，可一键加入评测集）。知识库列表新增「向量配置」列（默认或绑定的 Embedding Profile 名称），新增知识库弹窗可选择绑定的 Embedding 配置；右上角新增「配置列表」管理多个 Embedding Profile（新增 / 删除，被绑定时不可删）；「访问令牌」按钮打开访问令牌弹窗（令牌表：名称 + 前缀、知识库范围、最近使用、有效期、创建时间与吊销；「新增令牌」填名称 / 限定知识库多选（不选 = 全部已启用）/ 有效期天数，创建成功后弹窗一次性展示明文令牌、MCP 端点 `/api/v1/mcp` 与客户端配置示例，均可复制）。系统设置「知识库与记忆」新增检索模式 / 判断来源 / 判断模型 Profile 下拉（来自 `/api/v1/llm-profiles`）/ 多跳轮数 / 判断最低分 / 单文档注入上限。
- **知识组织层 P0（ADR-0064）**：分块抽屉每块增加「编辑」（弹窗改正文，保存后仅重嵌该块）与「修订记录」（弹窗列出历史修订并可回滚，回滚前自动快照当前内容）；检索调试面板增加「标签过滤（逗号分隔）」输入；访问令牌表格增加「工具范围」「限流」列，新增令牌表单可选择允许的 MCP 工具（不选=全部）并设置每分钟限流（0=不限）。
- **知识库 Wiki 与文档级 ACL（ADR-0065）**：知识库页新增「Wiki 知识」分区（Tabs）：顶部「编译 Wiki」按钮从 READY 文档生成/更新页面并提示新增/更新/跳过数量；页面表格展示标题 + slug、版本、来源锚点数、更新时间与「编辑」「修订记录」；编辑弹窗修改标题与 Markdown 正文（保存自动生成修订）；修订记录弹窗列出历史版本并可回滚。文档级 ACL 复用通用 `/api/v1/acl/knowledge_document/{documentId}` 接口，可在「权限治理」页按资源类型 `knowledge_document` 统一查看与配置。
- **工作台知识库绑定显示（ADR-0062）**：工作台不设独立「问知识库」入口与 `/knowledge` 页面（`GET /api/v1/agents` 的 `AgentCatalogItem` 透出 `knowledgeBaseKeys`）；会话头部 Agent 信息行展示当前 Agent 绑定的知识库——`知识库：全部已启用` / `知识库：<名称 / 名称>`（名称来自 `GET /api/v1/knowledge/bases`，获取失败退化为显示 key）/ `知识库：未使用`，`knowledgeBaseKeys` 缺失时不显示；引用来源抽屉保留知识库名标签、「原文已更新」标记与来源链接。
- **插件草稿生成**：插件管理页「生成插件草稿」按钮打开弹窗（插件 ID/名称/说明/版本/可信等级/只读开关、工具名/说明、入参 JSON Schema、返回模板），支持「预览」（展示 manifest + server.py）与「生成并安装」。
- **系统设置**：功能开关新增「钉钉/飞书渠道」「组织治理与 SCIM」「Agent 评测中心」，触发与渠道分组新增「IM 渠道确认超时（秒）」。
- **A2A 互操作（ADR-0099）**：能力接入分组新增「A2A 互操作」页（`features/a2a/A2aPage.tsx`，能力 `a2a`）：出站区展示 Agent Card（`/.well-known/agent-card.json`）与签名公钥 JWKS 地址（可复制）、暴露目标表（类型 Tag / 名称 / targetKey / Agent Card 地址 / 默认）；入站区「登记远程 A2A Agent」表格（名称、Agent Card URL、接口与 tenant、信任等级 Tag（verified 绿）、认证类型与是否已配置、卡片签名状态 Tag、启停开关、最近检查/错误、刷新卡片/编辑/删除）与登记/编辑弹窗（名称、Agent Card URL、信任等级、认证类型 NONE/BEARER/HEADER、自定义头名、凭据 Password 只写不回显、启用开关）；A2A 任务分页表（`PagedTable`：任务 ID、目标、状态 Tag、底层 Run/工作流运行、上下文、错误、更新时间）。工作流编排页步骤类型新增「A2A Agent」：选择已登记远程 Agent、提示词模板、超时秒数（默认 1800）与失败重试次数（0~5），画布/运行详情展示 `A2A #remoteAgentId` 与输出；企业接入页 OAuth 应用 scope 选项新增 `a2a · A2A 互操作协议端点`；系统设置页自动渲染 `features.a2a` 与 `a2a.*` 分组。
- **权限治理（ADR-0069）**：组织管理分组新增「权限治理」页：ACL 条目分页（ID / 资源 `resourceType #resourceId` / 主体类型 Tag + 主体 ID / 权限 / 效果 ALLOW 绿 · DENY 红 / 创建时间 / 撤销），面板头部按资源类型、资源 ID、主体类型、主体 ID 筛选并可重置；「授予权限」弹窗（资源类型 agent / knowledge_base / knowledge_document、资源 ID、主体类型 USER / ROLE / ORG、主体 ID、权限默认 USE、效果 ALLOW / DENY）；「权限判定」弹窗（资源类型、资源 ID、用户 ID、权限默认 USE → 提交后展示「允许 / 拒绝」结论）；面板说明注明无条目默认允许、DENY 优先、ADMIN 恒放行与 ORG 继承口径 | `ListPanel` + `PagedTable` + `ModalForm` + `Alert` + `Popconfirm` |

### 5.3 统一版式规范（管理端）

- **列表页**：统一使用 `ListPanel` 白底面板（圆角 14px、细边框、轻阴影），面板头部左侧为标题 + 12px 说明，右侧为主操作按钮（新增/安装/上传）；需要筛选时使用面板内 `.plugento-list-filters` 行；表格使用 `PagedTable` 并隐藏自带工具栏（不传 `headerTitle`/`toolBarRender`），避免页面标题与表头重复。
- **表格**：表头 12px 灰色加粗、正文 13px；操作列统一为 `size="small" type="link"` 按钮；长 ID/URL/路径/错误信息单行省略并带 tooltip；数量列右对齐并千分位显示；固定合理列宽并配置 `scroll.x` 防挤压。
- **卡片页（Agent/技能市场）**：用 `SectionHead` 统一区块标题、说明与操作；卡片网格 `Row gutter=[16,16] align="stretch"`，卡片 `height:100%` 且内部 flex 纵向布局，描述/技能/提示词区固定最小高度，操作按钮通过 `margin-top:auto` 底部对齐，保证同排卡片等高、按钮齐平。
- **用量统计**：统计卡 4 列网格（≤1100px 两列、≤640px 单列），图标底色 `#eff4ff`、主色 `#2563eb`，数值 24px tabular-nums。
- **空态**：列表空态沿用 AntD Table Empty；卡片页空态使用虚线边框 `plugento-empty-card`。

### 5.4 列表分页统一要求

- 所有列表接口返回 `PageResult{items,total,page,size}`；所有列表页使用 `PagedTable` 或分页器，禁止一次性加载全量。
- 默认 `page=1,size=10`，`size` 上限 100；前端 `PAGE_SIZE_OPTIONS=[10,20,50]`。
- 搜索/筛选变化回到第 1 页；删除最后一页最后一条后回退页码。

## 6. `plugin-ui` 宿主

`frontend/packages/plugin-ui` 提供 `PluginFrame`：以沙箱 iframe 加载插件 UI（`sandbox="allow-scripts"`），通过 `postMessage` 实现 `plugin-ui/v1` 握手、主题变量下发与事件订阅；校验消息 `source`、`origin` 与协议版本，不向 iframe 暴露宿主 token。

rc.3 另提供前端扩展点注册表：`ExtensionRegistry` / `ExtensionSlot` / `registerExtension`，插槽名见 [extensions-and-slots.md §6.1](../extensions/extensions-and-slots.md)；内置功能（聊天消息复制）走同一接口，`apps/web/src/extensions/builtinExtensions.tsx` 在入口注册。

## 7. 可访问性与细节约定

- 所有图片（`AgentIcon` 静态回退）带空 `alt` 作装饰；按钮均有中文文本或 Tooltip；表单错误就地提示。
- 确认卡、运行中状态、错误提示必须有清晰文本，不仅依赖颜色。
- 长内容（工具参数、审计 JSON、事件 payload）使用等宽字体并单行省略/滚动，抽屉可滚动。
- 空状态使用 `Empty`/`Welcome`；加载态使用 `Spin`/`Skeleton`；危险操作使用 `Popconfirm`。

## 8. 模型路由网关管理端（`@plugento/gateway-admin` 共享包，嵌入 `apps/admin`）

网关管理页面抽到 `frontend/packages/gateway-admin`（只从 `@plugento/ui` 导入组件，白蓝企业风），由 `GatewayClientProvider` 提供 `GatewayClient`（可配置 API 基地址与 Token 获取函数）：

- **嵌入 Plugento 管理端（生产形态）**：`apps/admin` 的「路由网关」菜单渲染 `GatewayAdminPanel`（内部子标签：流转图 / Provider 与 Key / 模型路由 / 客户端 Key / 请求日志），`baseUrl=/api/v1/admin/gateway`、`getToken=() => ''`（同源 Cookie 自动携带）；无独立登录页/Admin Token 输入，SSE 经 Java 后端代理透传；401 时清除登录态回到系统登录页。
- **独立模式（开发/可选）**：`apps/gateway` 使用同一共享包 + 自己的登录壳（Admin Token 存 `localStorage`）与 224px 侧栏；生产 8042 反代只暴露 `/v1/*` 与 `/healthz`，不再对公网开放独立管理页。
- **流转图**：顶部 5 张统计卡（总请求 / 改道 / 活跃请求 / Prompt Tokens / Completion Tokens）；中间 SVG 流转画布展示三列节点：客户端（Plugento Agent / 外部运行底座 / OpenAI 客户端）→ 中央 `plugento-gateway` 节点 → 右侧最多 4 个 Provider 卡片；连接线为贝塞尔路径，请求进行中时客户端到网关、网关到 Provider 的路径以虚线流动 + `<animateMotion>` 光点动画（阶段色：开始浅蓝 / 选路靛蓝 / 流式蓝 / 完成绿 / 失败红 / 取消灰），网关节点与当前节点高亮/脉冲；Provider 卡片显示 Key 数量或当前请求的 `生成中·首字` / `耗时·tok/s` / `失败原因`；下方「最近请求是怎么路由的」实时列表（SSE 推送进行中请求 + 最近日志），展示决策链、耗时、首字、速度、tokens、缓存命中与改道次数，点击打开详情抽屉。SSE 通过 `fetch` 读取 `GatewayClient.streamUrl`（带鉴权 header），断线 2.5s 重连，事件完成 9 秒后从动画列表移除。
- **流转图**：顶部 5 张统计卡（总请求 / 改道 / 活跃请求 / Prompt Tokens / Completion Tokens）；中间 SVG 流转画布展示三列节点：客户端（Plugento Agent / 外部运行底座 / OpenAI 客户端）→ 中央 `plugento-gateway` 节点 → 右侧最多 4 个 Provider 卡片；连接线为贝塞尔路径，请求进行中时客户端到网关、网关到 Provider 的路径以虚线流动 + `<animateMotion>` 光点动画（阶段色：开始浅蓝 / 选路靛蓝 / 流式蓝 / 完成绿 / 失败红 / 取消灰），网关节点与当前节点高亮/脉冲；Provider 卡片显示 Key 数量或当前请求的 `生成中·首字` / `耗时·tok/s` / `失败原因`；下方「最近请求是怎么路由的」实时列表（SSE 推送进行中请求 + 最近日志），展示决策链、耗时、首字、速度、tokens、缓存命中与改道次数，点击打开详情抽屉。SSE 通过 `fetch` 读取 `/admin/api/stream`（带 Authorization header），断线 2.5s 重连，事件完成 9 秒后从动画列表移除。
- **Provider 与 Key**：每个 Provider 一张白底面板（名称/类型/启停/超时/Base URL + 操作按钮），内嵌 Key 表格（名称、脱敏前缀、权重、启用/冷却状态及 lastError Tooltip、编辑/删除）；Provider 弹窗字段：名称、Base URL、类型（openai / anthropic 预留）、超时秒数、启用；Key 弹窗字段：名称、API Key（编辑时留空保持）、权重、启用。
- **模型路由**：表格展示模型别名、上下文窗口、按优先级排列的路由标签（`P{priority} · Provider → 上游模型`）、启用状态；编辑弹窗含别名、上下文窗口数字输入、启用 Switch 与动态 `Form.List` 路由行（Provider 下拉 / 上游模型 / 优先级 / 权重 / 启用 / 移除 / 添加路由）。
- **客户端 Key**：列表展示名称、Key 前缀、允许模型（空 = 全部模型）、状态、创建时间；签发后顶部蓝底提示只在本次展示一次明文 Key（可复制），编辑不可改明文 Key。
- **请求日志**：状态筛选（成功 / 失败 / 已取消）+ 按模型搜索 + 分页（10/20/50 + 快速跳转）；表格列：时间、客户端、请求模型、路由结果、状态、耗时/首字、Prompt+Completion Tokens 与缓存、改道、查看；详情抽屉 `RequestDetailContent` 展示完整元信息、错误、路由轨迹（每次尝试的 Provider/Key/上游模型/outcome/HTTP 状态/耗时/错误）以及 `ContextBreakdownCard`：已用/上下文窗口大数字与占比、提示词缓存命中率与绿色进度条、按类别着色的上下文分块（系统提示词紫、工具定义青、文件/图片绿、工具结果橙、对话轮次蓝、剩余空间灰色虚线）及各块 token 占比。

## 9. 历史

- 曾实现“玻璃拟态”主题（提交 `f9195788`），实际评审后被否；在 `08bf4117` 整体替换为当前白蓝企业风。[ADR-0003](../adr/ADR-0003-clean-white-blue-enterprise-ui.md)
- 2026-12-28：工作台布局改版（扁平侧栏、ghost 顶栏、居中空态、悬浮输入卡、空产出区隐藏）先以暖白纸感落地（ADR-0052），随后默认配色回归白蓝并新增本地主题定制（白蓝/暖白预设 + 自定义强调色），管理端保持白蓝。[ADR-0052](../adr/ADR-0052-workbench-warm-paper-ui.md)、[ADR-0053](../adr/ADR-0053-workbench-white-blue-and-theme-customization.md)
