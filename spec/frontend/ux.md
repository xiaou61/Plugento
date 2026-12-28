# 04 · 前端与用户体验

> 状态：Active · 版本：`0.0.1-rc.4`（rc.4 规格先行） · 更新：2026-12-27

## 1. 设计方向

- **简约白蓝企业风**：纯白卡片 + `#f5f7fb` 浅灰蓝画布 + 细边框（`#e2e8f0`）+ 克制的轻阴影，主色 `#2563eb`；不使用毛玻璃/渐变叠层。
- **少自研、多复用开源**：业务页面只用 `@plugento/ui` 导出的组件，底层为 Ant Design 6、Ant Design X 2（对话类）、ProComponents 3（ProTable/ProForm/ProLayout 等）；自研仅在通用库缺口处（`PagedTable`、`AgentIcon`、`MarkdownContent`、主题 token）。
- **组件库即产品资产**：`@plugento/ui` 是团队自己维护的组件库入口，所有应用禁止直接依赖 antd/ant-design-x/pro-components，统一由它二次导出。
- **中文优先**：管理端分组、槽位、审计动作、错误提示均为中文；AntD/X locale 统一 zh_CN。

## 2. `@plugento/ui` 设计令牌

令牌集中在 `frontend/packages/ui/src/theme.tsx`（`plugentoTheme` + `PlugentoProvider`），全局样式变量在 `frontend/packages/ui/styles/base.css`。

| 类别 | 令牌 |
| --- | --- |
| 主色/状态 | primary `#2563eb`、success `#16a34a`、warning `#d97706`、error `#dc2626` |
| 背景 | base/container `#ffffff`、layout `#f5f7fb`、fillAlter `#f8fafc`、fillSecondary `#f1f5f9` |
| 文字 | 主 `#0f172a`、次 `#475569`、辅助 `#64748b` |
| 边框 | `#e2e8f0`、次级/分割线 `#eef2f7` |
| 圆角 | 基础 10、大 14、小 8 |
| 阴影 | `0 1px 2px rgba(16,24,40,.04), 0 4px 12px rgba(16,24,40,.04)` |
| 字体 | `'Inter','PingFang SC','Microsoft YaHei','Segoe UI',system-ui,...`，14px |
| 控件高度 | 36；顶栏 64 |
| 导航 | 悬浮 `#f5f8ff`/`#1d4ed8`；选中 `#eef4ff`/`#1d4ed8`；分组标题 12px `#94a3b8` |

组件级调整（Layout/Menu/Table/Card/Modal/Drawer/Button/Input/Select/Tabs/Pagination/Message）同文件维护；修改主题只改这里，不在业务页面写样式覆盖。

### 2.1 通用组件

- **`PagedTable`**：基于 `ProTable`，默认每页 10、可选 10/20/50、显示总数（`共 N 条`）、快速跳页；所有管理端列表页必须使用。导出 `DEFAULT_PAGE_SIZE`、`PAGE_SIZE_OPTIONS`。
- **rc.3 工作台新增交互**（仍只用 `@plugento/ui` 受控导出，白蓝企业风）：会话角色与成员标签、分享弹窗（`Modal` + `Select`/`Input` + 成员列表）、在场头像（`Avatar`/`Tooltip`）、Composer 发送目标 `Segmented` 与 `@` 提及面板、时间线 `chat` 类型消息样式与发送人标签；rc.3 扩展项：头部站内通知铃铛（`Popover` + 列表 + 全部已读，懒加载分包）、聊天消息「编辑/撤回」行内操作与「已编辑」/已撤回样式、分享弹窗「跨工作区搜索」开关与「免登录公开分享」链接创建/撤销、分享弹窗成员行「设为所有者」（`Popconfirm` 确认，转移后关闭并刷新角色）、侧栏共享会话行「退出会话」图标按钮（`Popconfirm` 确认，退出当前会话时回 `/`）、公开只读页 `/share/:token`（懒加载分包）、产出区「交互产物」版本切换与沙箱 iframe、聊天消息操作插槽 `ExtensionSlot`（内置「复制」）
- **rc.4 工作台新增交互**：`ask_user_question` 工具调用（结果非失败且参数可解析）渲染为澄清问题卡片（`Card` + 选项 `Button` + 自由文本 `Input`，`shared/clarify.ts` 解析/拼接；单选点选项直接发送选项文字，多选/多题点「发送回答」；其后再有用户消息、只读角色或公开分享页为只读；参数非法/工具失败回退普通工具卡片），回答走现有 `submitMessage(..., 'agent')` 创建新 Run
- **`LoginShell`**：系统工作台与管理端共用的登录页外壳（白蓝分栏企业风）：左侧深蓝渐变品牌区（品牌 mark、胶囊标语、主标题/说明、能力特性列表、底部流动 SVG 路径动画与脚注），右侧浅色表单区（白色登录卡 + 品牌 mark + 标题/副标题 + 表单插槽 + 版权行）；支持 `features`、动态插槽与 `<900px` 单列响应式、`prefers-reduced-motion` 关闭动画。
- **`SsoLoginButtons`**：登录表单下方的企业登录入口；调用 `GET /api/v1/auth/sso/providers`，有启用提供方时显示分隔线与企业 SSO / 企业微信登录按钮（跳转 `/api/v1/auth/sso/{key}/login?returnTo=`），未配置时不渲染。
- **`AgentIcon`**：`icon` 为 `/...`、`http(s)://...` 时渲染图片（`<img>` 裁剪圆角），否则按 emoji/文本渲染，空值回退 `🤖`；尺寸通过 `size` 控制。
- **`MarkdownContent`**（从 `@plugento/ui/markdown` 子路径导入，避免管理端入口打入 Markdown/KaTeX/Mermaid 依赖）：Agent 输出 Markdown 渲染（包装 `@ant-design/x-markdown`，见 [ADR-0029](../adr/ADR-0029-agent-output-markdown-rendering.md)）。`content` + `streaming`；流式期按标题分段增量解析（`incremental`）、半截强调/行内码/链接文字按已写完显示（`incompleteMarkdown: 'complete'`）、新文本淡入 + 尾光标 `▋`（`prefers-reduced-motion` 下关闭动画），结束后按最终原文一次性渲染；中文标点紧邻强调（`**重点：**后文`）按 `marked-cjk-friendly` 规则生效（仅 CJK 紧邻定界符时采用，纯英文不变）。代码块自绘头部（语言名 + 复制按钮，围栏未闭合显示「生成中」并禁用复制，流式期 `pre` 贴底跟随、上滚取消），语法高亮按需注册 refractor 常用语言（未知语言、超过 5 万字符的块回退纯文本）；表格包横向/纵向滚动容器（限高 360px、表头吸顶）；公式（KaTeX 插件）与 Mermaid 按需懒加载——Mermaid 仅在围栏闭合后出图（`securityLevel: 'strict'`、白蓝主题变量），失败回退源码并提示「图表渲染失败，显示源码」；原始 HTML 一律转义为文本；链接仅放行 `http(s)`/`mailto`/相对地址，外链 `target="_blank" rel="noopener noreferrer"`；图片默认只加载同源/相对/`blob:`，外链与 `data:` 显示「图片已隐藏」占位；行内引用 `[n]`（`citationRanks` + `onCitationClick`）仅在命中传入引用序号时渲染为可点击角标，未命中或未传时保持原文，行内代码与普通链接 `[n](...)` 不受影响。样式集中在 `packages/ui/styles/base.css` 的 `.plugento-md`。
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
  - 前端工程化门槛（Phase 4）：`pnpm lint`、`pnpm format:check`（含 admin/web/ui/core/app-kit 源码与 scripts）、`pnpm test`（core HTTP、app-kit Provider、UI AgentIcon/MarkdownContent、管理端路由注册表、工作台会话切换/纪要/引用测试）、`pnpm -r typecheck`、`pnpm -r build`、`pnpm bundle:check`（gzip 产物体积预算：管理端首屏/合计 ≤950 KB、单 chunk ≤420 KB；工作台首屏 ≤480 KB、单 chunk ≤480 KB、含懒加载合计 ≤1600 KB——首屏按 `dist/index.html` 的入口脚本与 modulepreload 统计，公式与 Mermaid 懒加载 chunk 不计入首屏）随 CI 执行。
- 构建/校验：`cd frontend && pnpm -r build`（各包 `tsc` + Vite build）；`pnpm lint`（ESLint）、`pnpm test`（Vitest）、`pnpm -r typecheck`、`pnpm bundle:check`；CI 同步执行。
- 开发代理：Vite dev server 将 `/api` 代理到后端（默认本地 `http://localhost:8080`，可用环境变量覆盖）；生产由 nginx 同源反代，无需配置 API 基地址。
- 会话：浏览器不保存任何 Token（并清理旧版 `plugento.accessToken` localStorage 残留）；`apiRequest` / `api` / `uploadForm` / `streamSse` / 下载均使用 `credentials: 'same-origin'` 自动携带 HttpOnly Cookie；页面加载调用 `/api/v1/auth/me` 恢复登录态，401 回到登录页；退出调用 `/api/v1/auth/logout` 吊销会话并清 Cookie。

## 4. 工作台（`apps/web`）

单页三栏/两区结构（`App.tsx` 壳层 + `features/auth|sessions|chat|citations|summary|memory|knowledge`）：

1. **左侧栏（默认 264px，可拖拽 200–480px）（Hermes 风格按 Agent 分组；rc.3 增加「我的会话 / 共享给我的」分组与所有者/角色角标）**：顶部品牌 + 退出、全宽「新会话」按钮（使用当前选中的 Agent）、会话历史搜索框（输入 300ms 防抖调用 `GET /api/v1/sessions/search`，展示匹配会话行）；rc.3 共享给我的会话显示所有者与我的角色（所有者/编辑者/参与者/查看者）角标，点击进入 `/chat/<id>`；共享会话行尾有「退出会话」图标按钮（`Popconfirm` 确认后调用 `DELETE /api/v1/sessions/{id}/members/me`，从列表移除，当前会话则清空并回到 `/`）；下方 `Agents` 列表按 Agent 分组：每个 Agent 是一张卡片（`AgentIcon`、名称、外部标签、`N 个对话`、该 Agent 下新建会话的 `+` 按钮、展开/收起箭头），当前 Agent 卡片蓝底高亮；卡片下方缩进展示该 Agent 的会话行（小圆点、标题单行省略、相对时间 `刚刚 / N分钟前 / N小时前 / N天前 / MM-DD`），当前会话浅蓝高亮；点击 Agent 卡片切换新会话目标 Agent；底部为用户信息卡（姓名 · 角色）。会话一次请求 `page=1&size=100` 后按 `agentProfileId` 分组，侧栏不再分页；没有 Agent 归属的会话归入「其他对话」组。
2. **顶栏**：当前会话标题；当前 Agent 的图标/名称/分类/绑定技能；rc.3 显示会话成员/在场头像（`presence.count/names` 与成员数）与「分享」按钮（仅 Owner 打开分享弹窗：成员搜索 `GET /api/v1/member-directory?q=`、选择角色（查看者/参与者/编辑者）、已分享成员列表改角色/移除/「设为所有者」（`Popconfirm` 确认，转移成功后关闭弹窗并刷新会话与列表）、所有者行仅显示「所有者」不可移除、复制链接 `${origin}/chat/<sessionId>`；收到 `session.event` 的 `NOTICE(kind=owner-transferred)` 后刷新会话详情与侧栏角色）；右侧操作：`清空上下文`（Popconfirm 确认，保留历史）、`压缩上下文`、`分叉会话`（运行中禁用）、知识库开启时的「记忆」「刷新纪要」（手动刷新仅 Participant+；查看纪要 Viewer+）、办公/编码模式 `Segmented` 切换，以及运行状态徽标（运行中/就绪）。**按角色裁剪**：Viewer 隐藏全部写操作与输入区（只读时间线 + 可确认看流 + 可反馈）；Participant 隐藏清空/压缩/分叉/重新生成与分享，且只对自己发起的 Run 显示确认卡/取消/取消排队；Editor 显示上下文操作与所有 Run 的确认/取消但隐藏分享/删除；Owner 显示全部。
3. **聊天主区**：空状态 `Welcome`；存在会话纪要时顶部展示「会话纪要」卡片（覆盖至第 N 条消息 + 刷新按钮）；消息时间线按 `SessionDetail.events` 完整恢复（rc.3 起 `USER_MESSAGE`/`QUEUED_MESSAGE` 显示发送人姓名，新增 **`chat` 类型时间线项**：人类聊天消息按发送人样式展示并带「聊天」标记，`@Agent`/`@成员` 高亮，`mentions` 只做展示不通知）：用户/助手 `Bubble`（助手消息与实时流式气泡用 `MarkdownContent` 渲染 Markdown——代码高亮/复制、表格横滚、链接与外链图片安全默认值，行内引用 `[n]` 可点击打开引用来源抽屉，流式期增量解析不露原始标记；失败保留的部分回答带「已中断」标签）、可折叠「思考过程」、计划卡片、工具卡片（执行中/完成/失败；办公模式显示中文步骤名 + 「数据改动：…」摘要且不展示原始参数 JSON，编码模式显示原始工具名 + 可展开参数块；结果可展开）、通知条（恢复/降级/取消/中断）、上下文边界分隔线（压缩时展示「此前对话摘要」卡片）；实时运行按 SSE 增量在时间线尾部渲染思考、计划、工具、流式回复，结束后刷新事件；消息区仅在用户贴底（距底 ≤48px）时自动跟随新内容，上滚后停止跟随并显示「回到底部」按钮，打开/切换会话回到顶部并恢复跟随；长会话历史时间线按事件 `useMemo` 缓存并让行组件 `memo` 化，`.plugento-timeline-row` 用 `content-visibility: auto` + `contain-intrinsic-size` 跳过视口外渲染；助手消息下方展示可点击的引用标签 `[n] 文档名 · 锚点`（打开「引用来源」抽屉）；消息悬停操作：用户消息「回退到这里」；助手消息「复制」「查看原文/查看渲染」「有帮助 / 没帮助」（再次点击取消，状态随 `SessionDetail.feedbackByRun` 回显）「从此分叉」，最后一条助手消息另有「重新生成」（复用最后一条用户提问与附件/技能重跑，运行中禁用）；确认卡（工具名/参数摘要或原始 JSON/同意或拒绝按钮，调用 `POST /runs/{id}/confirm`）；rc.4 澄清问题卡片（蓝边卡片：`澄清提问` 标签 + `header` 标签 + 问题文本 + 选项按钮与描述说明 + 自由文本输入；仅最近一条且其后无用户消息的澄清卡片可交互，`onClarifyAnswer` 走 `submitMessage(..., 'agent')`）；聊天主区可拖拽文件（`dragenter/dragover/drop`，显示「松开鼠标，上传附件」遮罩）上传；输入区 `Sender`（运行中仍可输入，发送后进入排队）+ 技能可勾选标签 + 附件上传列表；运行中已排队消息以「排队中」卡片展示在输入区上方（rc.3 显示发送人，按角色/本人决定是否可取消）。rc.3 Composer 增加 **发送目标切换**「对 Agent / 对成员」（按 用户 × 会话 记忆在 localStorage，key `plugento.chatTarget.<userId>.<sessionId>`，默认对 Agent）：对成员发送走 `POST /api/v1/sessions/{id}/chat-messages` 不建 Run；对成员模式下内容含显式 `@Agent` token（`@` 面板插入或手输精确串）时转为 `POST /runs`；`@` 提及面板列出 Agent 与同工作区成员（成员来自 `member-directory`），选成员插入 `@姓名` 文本并在 `mentions` 记录；Viewer 不渲染输入区。
4. **产物/文件区（默认 292px，可拖拽 200–560px，窄屏 <960px 隐藏）**：上传附件、Agent 生成的 Artifacts，可下载（`GET /files/{id}/content`）；知识引用列表可点击打开引用来源抽屉。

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
| 智能体（条件显示） | `workflow` | 工作流编排（仅当能力清单含 `workflow` 时显示；rc.4 起支持条件分支步骤） |
| 运行治理（条件显示） | `eval` | 评测中心（仅当能力清单含 `eval` 时显示） |
| 能力接入 | `models` | 模型配置 |
| 能力接入 | `slots` | 槽位绑定 |
| 能力接入 | `extensions` | 插件管理 |
| 运行治理 | `runs` | 运行记录 |
| 运行治理 | `scheduled` | 定时任务 |
| 工作流编排（条件显示） | 能力清单含 `workflow` 时可见：工作流定义分页（ID/名称/步骤摘要/状态/更新时间/操作）与新建/编辑弹窗（名称、说明、启用、步骤列表：类型 `agent`/`approval`、步骤名称、Agent 选择、提示词模板 `{{input}}`/`{{previous}}`、添加/删除步骤）；「运行」弹窗输入文本触发；运行记录分页每 4 秒自动刷新并在详情抽屉展示步骤状态/提示词/子会话与子运行号/步骤输出/错误，等待审批的 approval 步骤提供「通过并继续 / 拒绝」，未终态运行可取消 | `ListPanel` + `PagedTable` + `Modal` + `Drawer` + `Select` + `Tag` + `Input.TextArea` |
| 运行治理 | `webhooks` | Webhook 触发器 |
| 运行治理 | `usage` | 用量统计 |
| 运行治理 | `logs` | 操作日志 |
| 智能体 | `knowledge` | 知识库（仅能力清单含 `knowledge` 时显示） |
| 组织管理 | `members` | 成员管理 |
| 组织管理（条件显示） | `org` | 组织治理（仅当能力清单含 `org` 时显示） |
| 组织管理 | `access` | 企业接入 |
| 组织管理 | `settings` | 系统设置 |
| 能力接入（条件显示） | `gateway` | 路由网关（仅当能力清单含 `model-gateway` 时出现在导航中；页面复用 `@plugento/gateway-admin`） |
| 能力接入（条件显示） | `mcp-gateway` | MCP 网关（仅当能力清单含 `mcp-gateway` 时出现在导航中，与路由网关同级） |
| 能力接入（条件显示） | `external` | 运行底座（仅当外部 Agent 模块开启时出现在导航中） |

顶部展示当前页面标题/说明、管理员身份与退出；未登录展示 `LoginShell`（左侧品牌与控制台能力介绍、右侧管理员登录表单）。顶栏内容与页面主体同宽居中（`max-width: 1480px`，左右 24px 内边距）；主体背景 `#f5f7fb`，页面统一采用白底面板/卡片。

### 5.2 页面清单

| 页面 | 核心内容 | 组件要点 |
| --- | --- | --- |
| Agent 市场 | 工作区 Agent 卡片网格（默认/分类标签、描述、共享额度（5 小时/周/月 M 或「不限」）、用户默认额度（5 小时/周/月 M 或「不限」）、技能组合、可用插件标签、可用知识库标签（知识库能力开启且为自建 Agent 时）、提示词预览、编辑/用户额度/设为默认/删除）；5 个官方模板卡片安装；新建/编辑为右侧抽屉三步向导：①基本信息（图标 emoji 或上传图片、名称、分类、运行底座、简介）→ ②能力配置（绑定技能多选、可用插件多选、可用知识库多选（知识库能力开启时展示，默认选中全部启用知识库，不选表示不使用知识库）、系统提示词；外部底座仅提示说明）+「Token 限额」分组（全站共享额度与每用户默认额度，各含 5 小时/周/月 M 输入，留空或 0 表示不限）→ ③确认发布（信息摘要含共享/用户默认 Token 限额、可用插件、可用知识库、设为默认/启用），分步校验、可返回上一步；「用户额度」弹窗：按用户设置 5 小时/周/月覆盖额度（留空继承默认，可提额或降额）、编辑/删除覆盖，展示当前用户默认额度 | `SectionHead` 区块标题 + 计数胶囊、`AgentIcon`、等高 `Card` 网格（底部操作对齐）、`Drawer` + `Steps` 分步表单、InputNumber（限额 M）、Modal + Form + Table（用户额度覆盖）、Upload 图标（≤1MB，magic 校验） |
| 技能市场 | 工作区技能卡片（插件/自定义、启停、Key、说明与提示词预览、编辑/删除或只读提示）+ 统一分页条；5 个技能模板卡片（已安装/可安装、一键安装） | `SectionHead`、等高卡片网格、`plugento-card-pagination` 分页条（总数 + 每页条数 + 分页器）、`ModalForm` |
| 知识库（条件显示） | 能力清单含 `knowledge` 时可见（由「系统设置」`features.knowledge` 运行时开关控制）：知识库表格（统一分页：名称/Key/说明/启停/管理文档/删除）与「测试 Embedding」「Embedding 配置」入口；选中知识库后展示文档表格（统一分页：状态 READY/READY_LEXICAL/FAILED、分块数、错误、分块/重建索引/删除）与「重建全部」、上传、召回测试输入框+命中片段列表；切换知识库时清空旧文档、检索结果并关闭分块抽屉；分块预览抽屉展示序号/锚点/是否向量化/token 数/正文；Embedding 弹窗（name/baseUrl/model/dimensions/apiKey 只写不回显） | `ListPanel` + `PagedTable` + `Upload` + `ModalForm` + `Drawer` + `List`；长期记忆面板（标题/内容/共享或个人/新增/删除，共享仅 ADMIN）；工作台运行完成后在右侧「产出文件」下方显示「知识引用」列表（rank、文档名·锚点、片段摘要，可点击打开引用来源抽屉） |
| 模型配置 | 模型分页、新增/编辑/删除、默认标识、上下文窗口（tokens，默认 128000）、`hasApiKey`（密钥不回显）；新增/编辑模型弹窗的「模型」字段右侧有「获取模型」按钮：按当前 Base URL + API Key 调用后端 `POST /api/v1/llm-profiles/models`，在弹窗中搜索/点选模型并回填 | `ListPanel`（标题/提示/右侧「新增模型」）+ `PagedTable` + `ModalForm` + `LlmModelPickerField`（`ProFormDependency` + 选择弹窗）+ `ProFormDigit`（上下文窗口） |
| 槽位绑定 | 14 个槽位按作用域分 2 组卡片展示：**Agent 运行能力**（HARNESS / CONTEXT / POLICY / TRIGGER，作用于自建 NATIVE Agent 的运行链路）与**平台基础设施**（MODEL_PROVIDER / TOOL_PROVIDER / MCP_HOST / CHANNEL / EXECUTOR / FILE_STORAGE / IDENTITY / EXTENSION_SOURCE / UI / TELEMETRY，全平台共用）；卡片显示说明、当前实现与「可切换 / 仅内置实现」标签，仅登记多个实现的槽位显示可点击的「切换为」选项按钮（当前项高亮禁用），单实现槽位只读；顶部提示切换仅对当前工作区生效并持久化保存（未绑定工作区沿用平台默认实现），Agent 级配置在「Agent 市场」维护 | `SectionHead` 分组标题 + 作用域说明、等高 `Card`、可点击选项按钮（不使用拖拽） |
| 插件管理 | 仅展示**工具插件**（`kind=TOOL_PLUGIN` 且非 builtin）；卡片网格显示图标、名称、版本、启停状态、简介、接入方式标签（`网关接入 · serverRef` / `本地进程`）、运行隔离标签（按工作区隔离 / 全局共享）、可信等级中文标签（官方内置 / 已验证 / 社区）；卡片操作：配置 / 日志 / 版本 / 卸载（仅 `removable`）与启用 / 停用；「插件设置」弹窗可选择运行隔离模式（默认「按工作区隔离」；全局共享时提示只使用一份全局配置）并编辑扩展配置项；右上「从 MCP 网关接入」（能力 `mcp-gateway` 时显示：选择网关 Server / 开放工具 / 可信等级自动生成并安装清单）与「上传插件包 zip」（≤20MB）；无插件时显示空态 | `SectionHead`（计数胶囊 + 说明）+ 等高 `Card` 网格（`plugento-market-card`）、Upload、Modal + Form、插件设置 Modal、日志 Drawer、版本历史 Modal |
| 运行记录 | 顶部反馈统计卡片（有帮助 / 没帮助 / 好评率，数据来自 `GET /api/v1/admin/runs/feedback-summary`，随刷新信号刷新）；运行分页（状态、反馈标签「有帮助/没帮助」、Token 右对齐、时间、错误、详情）；详情 820px 抽屉三 Tabs：**步骤**（瀑布图 + 时间线，含耗时/状态/摘要）、**事件**、**审计日志**，基本信息含「反馈」项；可从审计再跳到运行追踪 | 统计卡片（`plugento-feedback-stat-*`）+ `ListPanel` + `PagedTable` + Drawer、Tabs、Timeline、瀑布条 |
| 定时任务 | 定时触发器分页：名称、会话、cron 表达式、状态、下次执行、上次执行、错误；新建/编辑弹窗（名称、会话 ID、cron 表达式、提示词、启用）与启停/删除 | `ListPanel` + `PagedTable` + `ModalForm` |
| Webhook 触发器 | 分页：名称、tokenPrefix、会话、限流（单触发器覆盖或「跟随平台设置」）、启用、最近触发时间、最近错误；新建/编辑 ModalForm（名称、会话 ID、提示词、限流（次/分钟，留空跟随平台设置，0 关闭，0~600）、启用）成功后仅一次显示 token；启停/删除 | `ListPanel` + `PagedTable` + `ModalForm` |
| 用量统计 | 顶部 4 个统计卡（模型调用次数、Prompt Tokens、Completion Tokens、平均耗时 ms，千分位格式化，图标 + 24px 数值）；明细分页（Token 列右对齐） | `plugento-stat-grid`/`plugento-stat-card`、`ListPanel` + `PagedTable` |
| 操作日志 | 统一审计分页：动作中文筛选、关键字、成功/失败、重置筛选；列含时间/操作人/动作/目标/请求/结果/IP/错误信息/详情；**查看**详情抽屉（请求 JSON 脱敏、变更前后 diff、错误、UA）；审计详情中可“查看运行追踪”互链 | `ListPanel`（`filters` 行内筛选）+ `PagedTable`（长文本省略 + tooltip）+ Drawer、Descriptions、`<pre>` |
| 成员管理 | 成员分页、新增（用户名/密码≥8/显示名/角色）、移除 | `ListPanel`（右侧「新增成员」）+ `PagedTable` + `ModalForm` |
| 企业接入 | 两个区块：①身份提供方表格（名称、Provider Key、类型 OIDC/企业微信、配置摘要、启用状态、回调路径可复制、编辑/删除；新增/编辑弹窗按类型切换字段：OIDC issuer/clientId/scopes/secret；企业微信 corpId/agentId/apiBase/authorizeEndpoint/secret；允许邮箱域名、自动开通成员、启用）；②企业微信渠道表格（名称、Channel Key、复用的企业微信应用、默认 Agent、状态、回调路径可复制、编辑/删除；弹窗含 channelKey/providerId/defaultAgentProfileId/callbackToken/encodingAesKey/启用，密钥只写不回显；功能开关 `features.wecom-channel` 关闭时列表为空/接口 404） | `Flex` + 两张 `ListPanel` + `Table` + `ModalForm` + `ProFormDependency` |
| 系统设置 | 按分组展示平台运行设置：**功能开关**（知识库与记忆、企业微信渠道、代码执行、工作流编排）、**知识库与记忆**（检索 TopK、注入片段上限、分块最大字符数/重叠、文档大小上限、会话摘要阈值/保留最近消息数/记忆注入上限/自动摘要）、**触发与渠道**（Webhook 限流、企业微信确认超时）、**渐进披露**（rc.3：`tools.progressive` 工具渐进披露开关、`skills.progressive` 技能渐进披露开关、`tools.catalogMaxTokens` 工具目录 token 上限，说明仅影响自建 NATIVE Agent，默认关闭）、**意图与澄清**（v2-A/B/C 已落地，rc.4 开发中，默认关闭，ADR-0044：`features.intent` 意图与澄清模块开关、`intent.clarify` 是否提供 `ask_user_question` 内联澄清工具与澄清指引、`intent.maxClarifyQuestions` 单次调用最多问题数、`intent.shadow` LLM 影子信号仅写 Trace、`intent.fastPath` 规则快路提示、`intent.embeddingRoute` Embedding 路由提示；工作台为 `ask_user_question` 工具调用渲染问题卡片与选项按钮）；每项显示中文标签、key、说明、默认值与「默认值 / 管理端覆盖」标签，按类型渲染 Switch 或 InputNumber；每组「恢复默认」「保存本组」，保存/恢复后刷新能力清单驱动菜单显隐 | `Flex` + `ListPanel` + `Switch` + `InputNumber` + `Tag`；数据来自 `GET/PUT /api/v1/admin/settings` 与 `POST /api/v1/admin/settings/reset` |
| 路由网关（条件显示） | 能力清单含 `model-gateway` 时可见：顶部内部子导航（流转图 / Provider 与 Key / 模型路由 / 客户端 Key / 请求日志）+ 对应页面；无独立登录，复用 Plugento 管理端 JWT，经 `/api/v1/admin/gateway/**` 代理到内网 Go 网关 | `@plugento/gateway-admin` 的 `GatewayAdminPanel` + `GatewayClientProvider`（`baseUrl=/api/v1/admin/gateway`）；菜单显隐由 `GET /api/v1/capabilities` 的 `model-gateway` 能力决定 |
| MCP 网关（条件显示） | 能力清单含 `mcp-gateway` 时可见：顶部「实时流转」SVG（Plugento Agent → MCP 网关 → MCP Server 节点，进行中/成功/失败三色流动虚线与光点，完成/失败保留 9s；Server 节点显示调用中/完成耗时/产物数/失败原因；SSE 断线重连）+ MCP Server 卡片网格（名称/transport/serverRef、URL 或命令、超时、工具标签、密钥 key、最近错误、启停状态；操作：查看工具（N）/刷新工具/工作区凭据/OAuth-OBO/编辑/删除；卡片显示「熔断中」「OAuth · flow」标签；「工作区凭据」弹窗保存/清除工作区密钥覆盖；「OAuth/OBO」弹窗配置流量模式（client_credentials/token_exchange/obo）、Token URL、Client ID/Secret、Scope/Audience 与 obo 用户 ID 参数；「查看工具」抽屉按工具展示名称、只读/写操作/破坏性标签、描述与可展开入参 Schema，每个工具带「试调用」弹窗（JSON 参数 + 可选工作区 ID / 用户 ID / 用户令牌 userToken，展示成功/工具错误/请求失败、返回内容、structuredContent 与产物））+「登记 MCP Server」弹窗（http：URL/请求头/密钥请求头；stdio：命令每行一个参数/工作目录/环境变量/密钥环境变量；超时/启用；secret 只写不回显）+ 工具调用日志分页（时间/Server/工具/状态/耗时/运行 + 「追踪」跳转 Plugento 运行记录详情/错误，支持按 runId/toolCallId 筛选，随调用完成自动刷新）；无独立登录，经 `/api/v1/admin/mcp-gateway/**` 代理到内网 Go MCP 网关（`/stream` SSE 透传） | `SectionHead`、`plugento-market-card` 卡片网格、Modal + Form、`PagedTable`；菜单显隐由 `GET /api/v1/capabilities` 的 `mcp-gateway` 能力决定 |
| 运行底座（条件显示） | 模块开启时可见：运行底座分页（名称/Key、协议与沙箱、权限档、命令/镜像、状态、编辑/删除）；新增/编辑底座弹窗（底座 Key/名称/图标/分类/简介/Docker 容器内启动命令/沙箱模式（来自 `/status.sandboxModes`，默认 DOCKER，配置 OpenSandbox 后可选择 OPENSANDBOX）/沙箱镜像/权限档/env/secretEnv/启用） | `ListPanel` + `PagedTable` + `ModalForm`；菜单显隐由 `GET /api/v1/capabilities` 的 `external-agents` 能力决定；仅能力存在时加载运行底座与 `/status` |

### 5.2.1 rc.4 扩展页面（沿用白蓝企业风，只从 `@plugento/ui` 导入）

- **工作流条件分支**：「工作流编排」编辑弹窗步骤类型新增「条件分支」（表达式输入框 + 成立/不成立跳转选择：后续步骤号或「结束」）；运行详情展示条件结果与被跳过步骤（状态 CANCELLED / 条件分支跳过）。
- **钉钉 / 飞书渠道**：「企业接入」页在能力含 `im-channel` 时展示「钉钉 / 飞书渠道」区：类型 Tag、名称、Channel Key、配置摘要（appId · apiBaseUrl）、状态、回调路径（可复制）与新增/编辑/删除弹窗（选择钉钉/飞书、密钥只写不回显）；回调路径为 `/api/v1/channels/{type}/{channelKey}/callback`。
- **组织治理**：组织管理分组新增「组织治理」页：组织单元表格（名称/外部 ID/上级/成员数/添加成员/删除）、SCIM 令牌表格（令牌前缀、创建弹窗一次性展示 rawToken）、策略模板表格（设置项 JSON、创建、应用到工作区、删除）。
- **评测中心**：运行治理分组新增「评测中心」页：评测集表格（绑定的 Agent、用例数、用例抽屉内增删用例：输入/期望/匹配方式 CONTAINS/EXACT/REGEX、运行评测、删除）、评测运行表格（通过率、平均耗时、每 4 秒自动刷新）与结果抽屉（逐用例期望/实际输出/耗时/错误，运行中每 1.5 秒刷新）。
- **知识库企业连接器**：知识库文档源登记行新增连接器类型选择（http-json / Confluence / 飞书云文档）、按类型提示的配置 JSON 与凭据 JSON 密码输入框；文档源列表展示 `configuredSecrets` 字段名（不显示值）与 SYNCED/ERROR 状态。
- **插件草稿生成**：插件管理页「生成插件草稿」按钮打开弹窗（插件 ID/名称/说明/版本/可信等级/只读开关、工具名/说明、入参 JSON Schema、返回模板），支持「预览」（展示 manifest + server.py）与「生成并安装」。
- **系统设置**：功能开关新增「钉钉/飞书渠道」「组织治理与 SCIM」「Agent 评测中心」，触发与渠道分组新增「IM 渠道确认超时（秒）」。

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

- 所有图片（`AgentIcon`）带空 `alt` 作装饰；按钮均有中文文本或 Tooltip；表单错误就地提示。
- 确认卡、运行中状态、错误提示必须有清晰文本，不仅依赖颜色。
- 长内容（工具参数、审计 JSON、事件 payload）使用等宽字体并单行省略/滚动，抽屉可滚动。
- 空状态使用 `Empty`/`Welcome`；加载态使用 `Spin`/`Skeleton`；危险操作使用 `Popconfirm`。

## 8. 模型路由网关管理端（`@plugento/gateway-admin` 共享包，嵌入 `apps/admin`）

网关管理页面抽到 `frontend/packages/gateway-admin`（只从 `@plugento/ui` 导入组件，白蓝企业风），由 `GatewayClientProvider` 提供 `GatewayClient`（可配置 API 基地址与 Token 获取函数）：

- **嵌入 Plugento 管理端（生产形态）**：`apps/admin` 的「路由网关」菜单渲染 `GatewayAdminPanel`（内部子标签：流转图 / Provider 与 Key / 模型路由 / 客户端 Key / 请求日志），`baseUrl=/api/v1/admin/gateway`、`getToken=() => ''`（同源 Cookie 自动携带）；无独立登录页/Admin Token 输入，SSE 经 Java 后端代理透传；401 时清除登录态回到系统登录页。
- **独立模式（开发/可选）**：`apps/gateway` 使用同一共享包 + 自己的登录壳（Admin Token 存 `localStorage`）与 224px 侧栏；生产 8042 反代只暴露 `/v1/*` 与 `/healthz`，不再对公网开放独立管理页。
- **流转图**：顶部 5 张统计卡（总请求 / 改道 / 活跃请求 / Prompt Tokens / Completion Tokens）；中间 SVG 流转画布展示三列节点：客户端（Plugento Agent / 外部运行底座 / OpenAI 客户端）→ 中央 `plugento-gateway` 节点 → 右侧最多 4 个 Provider 卡片；连接线为贝塞尔路径，请求进行中时客户端到网关、网关到 Provider 的路径以虚线流动 + `<animateMotion>` 光点动画（阶段色：开始浅蓝 / 选路靛蓝 / 流式蓝 / 完成绿 / 失败红），网关节点与当前节点高亮/脉冲；Provider 卡片显示 Key 数量或当前请求的 `生成中·首字` / `耗时·tok/s` / `失败原因`；下方「最近请求是怎么路由的」实时列表（SSE 推送进行中请求 + 最近日志），展示决策链、耗时、首字、速度、tokens、缓存命中与改道次数，点击打开详情抽屉。SSE 通过 `fetch` 读取 `GatewayClient.streamUrl`（带鉴权 header），断线 2.5s 重连，事件完成 9 秒后从动画列表移除。
- **流转图**：顶部 5 张统计卡（总请求 / 改道 / 活跃请求 / Prompt Tokens / Completion Tokens）；中间 SVG 流转画布展示三列节点：客户端（Plugento Agent / 外部运行底座 / OpenAI 客户端）→ 中央 `plugento-gateway` 节点 → 右侧最多 4 个 Provider 卡片；连接线为贝塞尔路径，请求进行中时客户端到网关、网关到 Provider 的路径以虚线流动 + `<animateMotion>` 光点动画（阶段色：开始浅蓝 / 选路靛蓝 / 流式蓝 / 完成绿 / 失败红），网关节点与当前节点高亮/脉冲；Provider 卡片显示 Key 数量或当前请求的 `生成中·首字` / `耗时·tok/s` / `失败原因`；下方「最近请求是怎么路由的」实时列表（SSE 推送进行中请求 + 最近日志），展示决策链、耗时、首字、速度、tokens、缓存命中与改道次数，点击打开详情抽屉。SSE 通过 `fetch` 读取 `/admin/api/stream`（带 Authorization header），断线 2.5s 重连，事件完成 9 秒后从动画列表移除。
- **Provider 与 Key**：每个 Provider 一张白底面板（名称/类型/启停/超时/Base URL + 操作按钮），内嵌 Key 表格（名称、脱敏前缀、权重、启用/冷却状态及 lastError Tooltip、编辑/删除）；Provider 弹窗字段：名称、Base URL、类型（openai / anthropic 预留）、超时秒数、启用；Key 弹窗字段：名称、API Key（编辑时留空保持）、权重、启用。
- **模型路由**：表格展示模型别名、上下文窗口、按优先级排列的路由标签（`P{priority} · Provider → 上游模型`）、启用状态；编辑弹窗含别名、上下文窗口数字输入、启用 Switch 与动态 `Form.List` 路由行（Provider 下拉 / 上游模型 / 优先级 / 权重 / 启用 / 移除 / 添加路由）。
- **客户端 Key**：列表展示名称、Key 前缀、允许模型（空 = 全部模型）、状态、创建时间；签发后顶部蓝底提示只在本次展示一次明文 Key（可复制），编辑不可改明文 Key。
- **请求日志**：状态筛选 + 按模型搜索 + 分页（10/20/50 + 快速跳转）；表格列：时间、客户端、请求模型、路由结果、状态、耗时/首字、Prompt+Completion Tokens 与缓存、改道、查看；详情抽屉 `RequestDetailContent` 展示完整元信息、错误、路由轨迹（每次尝试的 Provider/Key/上游模型/outcome/HTTP 状态/耗时/错误）以及 `ContextBreakdownCard`：已用/上下文窗口大数字与占比、提示词缓存命中率与绿色进度条、按类别着色的上下文分块（系统提示词紫、工具定义青、文件/图片绿、工具结果橙、对话轮次蓝、剩余空间灰色虚线）及各块 token 占比。

## 9. 历史

- 曾实现“玻璃拟态”主题（提交 `f9195788`），实际评审后被否；在 `08bf4117` 整体替换为当前白蓝企业风。[ADR-0003](../adr/ADR-0003-clean-white-blue-enterprise-ui.md)
