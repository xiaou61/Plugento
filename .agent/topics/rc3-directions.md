# 专题：0.0.1-rc.3 候选方向总表

> 状态更新（2026-12-24 补充）：用户要求原「明确不纳入 rc.3」项全部纳入 rc.3（站内通知、消息撤回/编辑、公开分享链接、跨工作区、通用 ACL、多实例 Redis Pub/Sub、交互式 HTML 产物、知识库 Phase 3、前端扩展点 2.0、MCP 网关 OpenAPI 源），已落 ADR-0037～0042 与对应 spec/代码/测试。以下为原始记录。
>
> 原状态：方向构思 → **已拍板范围（2026-12-24）**：`rc.3 = 团队协作会话（Phase A→B，Phase C 按时间裁剪）+ 工具与文档渐进披露`。已新建 `rc3` 分支，拍板结论与落地契约见 `spec/` 与 [ADR-0034](../../spec/adr/ADR-0034-team-collaboration-sessions.md) / [ADR-0035](../../spec/adr/ADR-0035-progressive-tool-and-doc-disclosure.md)。
> 相关：[团队协作会话](team-collaboration.md)（主线）、[MCP 网关 OpenAPI 源](mcp-gateway-openapi-source.md)（并行候选）、[知识库与上下文](knowledge-and-context.md)、[Agent 运行沙箱扩展](agent-runtime-sandbox.md)（2026-12-24 追加讨论候选）、[ADR-0025](../../spec/adr/ADR-0025-knowledge-base-and-memory.md)、[ADR-0027](../../spec/adr/ADR-0027-frontend-modular-architecture.md)、[ADR-0030](../../spec/adr/ADR-0030-session-journal-and-context-lifecycle.md)
>
> 2026-12-24 追加讨论候选 R3-8「Agent 运行沙箱扩展」（见 [agent-runtime-sandbox.md](agent-runtime-sandbox.md)），不改变已拍板范围，待评审。

## 1. 一页结论

- **主线已定（2026-12-23 拍板）**：团队协作会话——同工作区成员按角色共享会话，地基是委托身份与权限刻度，体验上是可寻址深链 + 在场 + Chat mode + `@` 提及。
- **并行候选**：MCP 网关 OpenAPI 源（REST 接口零改动接入）、前端扩展点 2.0、工具与文档渐进披露、知识库 Phase 3 尾巴。
- **后置/研究**：交互式沙箱 HTML 产物、实施助手生成插件草稿、组织级策略模板。
- **明确不照搬 Pi Roam**：无沙箱 yolo 模式、Agent 热改宿主插件、免账号邀请链接、一次性 app/game 玩法。

## 2. 候选总表

| 编号 | 方向 | 定位 | 体量 | 风险 | 依赖 | 详细稿 |
| --- | --- | --- | --- | --- | --- | --- |
| R3-1 | 团队协作会话（含委托权限、深链分享、在场、Chat mode、`@` 提及） | **主线** | L | 中 | rc.2 隔离工作；ADR-0027 Phase 3 路由化；ADR-0030 会话事件 | [team-collaboration.md](team-collaboration.md) |
| R3-2 | MCP 网关 OpenAPI 源（网关内置 `openapi` 第三类 Server 源） | 并行候选 | M–L | 中（SSRF/误暴露） | 现有 MCP 网关（`http`/`stdio` 源、白名单、确认策略、遥测） | [mcp-gateway-openapi-source.md](mcp-gateway-openapi-source.md) |
| R3-3 | 前端扩展点 2.0（消息操作、composer 工具栏、会话侧栏、运行详情 Tab、设置分区、文件预览器） | 并行候选 | M–L | 中 | ADR-0027 垂直切片 | 仅 Pi Roam 调研记录，未成文 |
| R3-4 | 工具与文档渐进披露（工具命名空间 + 按需 describe；文档 outline/section 读；Trace 记 schema token 占比） | 并行候选 | S–M | 低 | 现有工具注册/提示词组装链路 | 仅 Pi Roam 调研记录，未成文 |
| R3-5 | 知识库 Phase 3 尾巴（Rerank/查询改写、外部 VectorIndex、企业文档源同步、OCR/表格增强） | 并行候选（可裁剪） | M | 低–中 | rc.2 知识库模块 | [knowledge-and-context.md](knowledge-and-context.md) §6 |
| R3-6 | 交互式产物：版本化沙箱 HTML widget（对账看板、报表、审批表单） | 研究/后置 | M–L | **高**（先有威胁模型） | 独立 origin 沙箱、产物存储；属 [agent-output-rendering.md](agent-output-rendering.md) 延伸 | 仅 Pi Roam 调研记录，未成文 |
| R3-7 | 更远：实施助手生成插件草稿 → 校验 → 走现有安装/确认/审计；组织级策略模板（插件白名单、确认严格度、模型/知识保留） | 更远 | — | — | 现有扩展生命周期与策略 | 仅 Pi Roam 调研记录，未成文 |
| R3-8 | Agent 运行沙箱扩展（外部 Agent 沙箱后端可插拔 / 自建 Agent 代码执行沙箱与 Code Mode） | 追加讨论候选（2026-12-24，未拍板） | M–L | 中–高 | 现有外部 Agent Docker 沙箱（`SandboxLauncher`）、可选模块机制 | [agent-runtime-sandbox.md](agent-runtime-sandbox.md) |

## 3. 主线 R3-1 摘要（详见 [team-collaboration.md](team-collaboration.md)）

目标：同工作区成员可按角色共享一个会话——看同一实时时间线、知道谁在场、像群聊一样互相说话、需要时 `@Agent` 干活；权限、审计与单写者队列不破。

- **角色量表**：Viewer / Participant / Editor / Owner；Owner 即 `sessions.user_id`，其余入 `session_members`；非成员一律 404 不泄露。
- **委托身份地基**：`runs.initiator_user_id`；`executeRun` 的运行身份从会话所有者改为 Run 发起人（贯通 `ContextAugmenter` 个人记忆、工具上下文、确认卡与审计）；有效权限 = 发起人权限 ∩ Agent 授权范围。
- **Chat mode**：`CHAT_MESSAGE` 会话事件（只进时间线与实时通道，不建 Run、不进模型上下文）；显式 `@Agent` 才唤起 Agent；未读聊天摘要注入下一次输入（`sessions.chat_heard_event_id`）。
- **在场与实时**：`SessionEventHub`（JVM 内存态，与 `RunEventHub` 同风格）+ 会话级 SSE `GET /api/v1/sessions/{id}/events/stream`；连接即在场、断开即离开，不落库；Run SSE 放宽到会话成员。
- **可寻址与分享**：web 路由化 `/chat/:sessionId`（补 ADR-0027 Phase 3）；分享弹窗 + 同工作区成员目录接口；`@Agent`、`@成员`（第一版只高亮，不做通知）。
- **分期**：Phase A 共享地基（成员表 + `SessionAccess` + 路由化 + 分享弹窗，不带实时也能用）→ Phase B 多人对话与在场（`CHAT_MESSAGE` + SSE + presence + 未读摘要 + 确认/取消多人规则）→ Phase C 体验完善（可裁剪）。

## 4. 并行候选摘要

### R3-2 MCP 网关 OpenAPI 源（详见 [mcp-gateway-openapi-source.md](mcp-gateway-openapi-source.md)）

网关加第三类 Server 源 `openapi`：管理端登记 OpenAPI 文档地址（`specUrl` / 可选 `baseUrl`），拉取解析为 operation 列表，管理员勾选白名单后生成工具；业务侧零改动。

- operation → tool：`operationId` 命名、`summary+description` 描述、path/query/header/body 合成入参 schema、GET/HEAD 推断只读、写操作标破坏性；默认全部不暴露。
- 调用转发按参数位置回填 HTTP 请求；鉴权只由网关注入（固定 headers / 工作区覆盖 / OAuth-OBO）；限流、熔断、健康探测、调用日志、SSE 流转、审计全部复用现有链路。
- Phase A 只读 GET 最小可用 → Phase B 写操作与完整参数 → Phase C YAML/multipart/用户级令牌。
- 主要风险：SSRF（限制协议与网段）、误暴露管理端写接口、OpenAPI 描述质量、文档漂移、`userToken` 用户级鉴权缺口。

### R3-3 前端扩展点 2.0

在 `@plugento/plugin-ui` 暴露受控扩展点注册 API（消息操作、composer 工具栏、会话侧栏、运行详情 Tab、设置分区、文件预览器等），内置功能走同一接口；依赖 ADR-0027 的垂直切片结构。体量 M–L，风险中（插件 UI 会扩大不可信代码的宿主面，需先定插槽契约与降级策略）。

### R3-4 工具与文档渐进披露

- 工具按命名空间分组、按需 describe，减少每次请求注入的 schema token；Trace 记录工具 schema 的 token 占比。
- 插件/平台文档支持先看大纲再按章节读取；prompt 只放当前生效的 AGENTS.md/skills。
- 体量 S–M，风险低，可与主线并行；需要核对现有工具提示词组装与 Trace 字段。

### R3-5 知识库 Phase 3 尾巴

[knowledge-and-context.md](knowledge-and-context.md) §6 原来把 Phase 3 标为「rc.2 收尾增强或放 rc.3」。现状核对（2026-12-24）：

- **已落地**：`knowledge_search` 内置工具（`plugento-knowledge` 的 `KnowledgeToolProvider`）；管理端知识库页已有「召回测试」输入框（`KnowledgePage.tsx`）；解析支持 md/txt/csv/json/html/pdf/docx/xlsx（`DocumentParser`）；向量检索走内置存储 + 库内计算，代码里没有独立的 `VectorIndex` 适配器。
- **尚未做**：Rerank / 查询改写（`KnowledgeToolProvider` 中无相关代码）、外部向量库适配器（`VectorIndex` 只是讨论稿规划）、企业文档源同步连接器、OCR / 表格增强（ADR-0025 明确首版不引入这些依赖）、召回质量评测面板。
- 建议：不作为 rc.3 主线，视时间窗口挑 1–2 项（优先 Rerank/查询改写与召回质量评测，纯增益不引入新依赖）。

### R3-6 交互式沙箱 HTML 产物（研究/后置）

版本化 HTML widget，每版保留，运行在独立 origin 沙箱 frame，可通过受限通道回传消息。适合对账差异看板、报表、审批表单。需要先有威胁模型（XSS/数据外泄/回传带宽与权限），模板与渲染沙箱都是新边界，不建议与主线同版本首发。

### R3-7 更远

实施助手生成插件草稿 → 校验 → 走现有安装/确认/审计（不热改内核）；组织级策略模板（插件白名单、确认严格度、模型/知识保留）。等 R3-1 委托权限与 R3-3 扩展点定型后再评估。

### R3-8 Agent 运行沙箱扩展（2026-12-24 追加讨论，详见 [agent-runtime-sandbox.md](agent-runtime-sandbox.md)）

- 现状：Plugento 只有外部 Agent 的 Docker 沙箱（`SandboxLauncher`：`docker run --rm -i`、挂载工作区与状态目录、`--cap-drop ALL`、CPU/内存/PID 限制、`--network` 可配；`LOCAL` 仅测试）；自建 Agent 没有代码执行沙箱。
- 起点：推文里的 **Monty**（pydantic/monty，Rust 写的 Python 子集语言级沙箱）不能替代外部 Agent 的 Docker 沙箱（起不了进程、无文件系统/网络/第三方库），但可作为自建 Agent 的轻量代码执行 / Code Mode 候选；且 Java 无官方绑定，需 sidecar / 远程 worker。
- 两个子方向（均已展开设计草案）：**A** 把 `SandboxLauncher` 抽成可插拔沙箱后端（`SandboxBackend` 契约；候选 OpenSandbox / Docker 单机 / K8s / microVM / 云沙箱服务），难点是 ACP stdio 与状态目录在远程沙箱里的桥接与同步，首推 OpenSandbox（Java SDK + 公司 1.2.0 运维经验），ACP 走沙箱内端口桥或 PTY；**B** 新建 `plugento-code-sandbox` 可选模块 + `python_run` 工具（BUILTIN 非只读默认确认，按 Run 隔离）；**首个运行时已定（2026-12-24）：OpenSandbox Code Interpreter**（完整 Python/kernel/产物），Docker 本地与 Monty sidecar 留作后续可选后端。
- 共用层：先各自适配 + 统一配置规范，A2/B2 都落 OpenSandbox 后再评估是否抽 `plugento-sandbox` 基础模块。
- 建议：不抢已拍板主线；若排进 rc.3，最小交付 A1（接口抽取）+ B1（模块骨架与一个后端），A2/B2 视时间放 rc.4。
- 2026-12-24 实现进展：A1（`SandboxBackend`/`SandboxSession`/`SandboxProcess` 抽象与 LOCAL/DOCKER 搬迁）与 B1（`plugento-code-sandbox` + `python_run` + 本地 Docker Python 执行后端 + `features.code-sandbox`）已在工作树实现（未提交）；ADR-0036 已落 `spec/adr/`。

## 5. 不照搬清单（Pi Roam）

- 无沙箱 yolo 模式（Agent 直接访问机器）、Agent 热改宿主插件并热生效。
- 免账号/免登录邀请链接（企业需要登录身份、审批与审计）。
- 通用 ACL 引擎 / thing-kind 数据模型重写、插件级自定义视图。
- 一次性 app/game 玩法；Radius 的「开源核 + 付费便利」只作商业模式参考。

## 6. 建议的 rc.3 组合（已拍板，2026-12-24）

**已拍板（2026-12-24）**：rc.3 范围 = **R3-1 团队协作会话（Phase A→B，Phase C 按时间裁剪）+ R3-4 工具与文档渐进披露**。R3-2（OpenAPI 源）、R3-3、R3-5、R3-6、R3-7 本期不做。R3-8（Agent 运行沙箱扩展）为同日追加讨论候选，未拍板、未计入上述范围。

四项关键确认：
1. 范围：主线 + 渐进披露（不带 OpenAPI 源等并行项）。
2. 协作权限：按 Viewer / Participant / Editor / Owner 角色量表（Participant 可给 Agent 发消息，确认/取消按发起人归属与角色判定）。
3. ADMIN：不自动可见工作区所有会话，必须被分享。
4. 分支与节奏：从 master 新建 `rc3` 分支，先落 `spec/` 与 ADR，改动留在工作树不提交。

两篇讨论稿里的待拍板问题汇总（建议为默认倾向，最终由人拍板）：

| # | 问题 | 出处 | 建议默认 |
| --- | --- | --- | --- |
| 1 | 会话角色是否就用查看者/参与者/编辑者/所有者四档；谁能确认写操作 | R3-1 §6-1 | 四档；参与者可答复自己发起的 Run，编辑者/所有者可操作任意 Run |
| 2 | Phase A 先不做实时（只靠刷新），Phase B 再上 SSE/在场 | R3-1 §6-2 | 接受，先做对权限和归属 |
| 3 | ADMIN 是否自动可见所有会话（合规查看） | R3-1 §6-3 | 默认不自动，需被分享或后续单独做合规视角 |
| 4 | `@成员` 第一版只高亮、不做通知 | R3-1 §6-4 | 接受，通知后续接企微/站内提醒 |
| 5 | 是否允许转移所有者/成员主动退出；被移除成员排队消息如何处理 | R3-1 §6-5 | 第一版不做转移与主动退出；移除时取消其排队消息并记 NOTICE |
| 6 | 多人会话给模型的用户消息是否加「发送人姓名」前缀 | R3-1 §6-6 | 加姓名前缀，不加 `messages` 列（改动小、可回退） |
| 7 | OpenAPI 源存储：`mcp_servers` 加列还是新表 | R3-2 §6-1 | `mcp_servers` 加 `type` 与 OpenAPI 配置/工具缓存列，沿用现有 Server 生命周期 |
| 8 | OpenAPI 首版是否只收 JSON、不收 YAML | R3-2 §6-2 | 只收 JSON |
| 9 | 是否允许数据面按请求指定 `specUrl` | R3-2 §6-3 | 不允许，只认管理端登记的 Server |
| 10 | 写操作默认不勾选、路径含 `admin` 等高风险提示 | R3-2 §6-4 | 接受 |
| 11 | 大响应截断上限与 `structuredContent` 约定 | R3-2 §6-5 | 待实现前定具体字节上限，默认截断并在结果里注明 |

## 7. 共性风险

- **单实例前提**：会话锁、`RunEventHub`、拟新增的 `SessionEventHub`、Run 事件缓冲都是 JVM 内存态；协作会放大这一点，部署文档必须写明单实例前提；多实例时统一换 Redis Pub/Sub。
- **委托身份贯穿面**：`executeRun` 里改运行身份会触及个人记忆、工具上下文、审计、确认；要逐一核对所有取 `session.userId` 的地方，避免越权或记忆写错人。
- **共享后的可见性**：纪要会话级、个人记忆按发起人、反馈按人、产物/引用跟会话；共享前逐个确认可见范围，不能顺带泄露所有者个人记忆。
- **外部运行底座（ACP）**：共享会话前需确认外部底座会话绑定在会话且在 `session/request_permission` 路径上确认人与角色判断生效。
- **安全边界**：R3-2 的 SSRF 与误暴露、R3-6 的沙箱隔离，都要在实现前写进 ADR 的威胁模型。
- **规格同步**：拍板后按 [AGENTS.md](../../AGENTS.md) 走「先 `spec/`/ADR，再代码 + 测试 + 文档/图」；当前所有方向稿只在 `.agent/topics/`，未改 `spec/`、未开 ADR、未提交。

## 8. 未验证点

- 未运行 Pi Roam、未逐行读其源码（其文档中 `target-api` 可能只是计划）。
- 未核对外部 ACP 底座对共享会话的完整兼容性（`getRun`/`subscribeRun` 与 `session/request_permission` 路径）。
- 未核对 R3-3 前端扩展点与现有 `@plugento/plugin-ui` / 槽位 API 的差距、R3-4 工具提示词组装现状的具体代码位置。
- 知识库 Phase 3 只 grep 了 `KnowledgeToolProvider`、`DocumentParser`、`VectorIndex` 与管理端「召回测试」入口，未通读 `KnowledgeService` 全文确认没有半成品的文档源同步或评测逻辑。

---

*本文为方向总表讨论稿，未改动任何代码与 `spec/`；拍板范围后按主线先落 `spec/`/ADR，再拆分实现任务。*
