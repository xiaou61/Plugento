# rc.3 线上自动化测试缺陷单（2026-12-25）

- 被测版本：`rc3` @ `e77f3d78`（quick-server 已部署）
- 测试方式：
  1. 线上 API 全功能自动化回归（`/api/v1` 72 个检查点，覆盖认证、管理端只读、平台设置、成员/Agent/会话、协作角色矩阵、聊天/编辑/撤回/@提及、通知、公开分享、会话 SSE、文件、ACL、跨工作区、知识库 Phase 3、记忆、HTML 产物、MCP 网关、审计与 Trace）
  2. 浏览器 UI 自动化（ego-browser）：工作台通知铃铛、对成员聊天、编辑/撤回、分享弹窗跨工作区开关、公开链接生成/只读页/撤销；管理端 17 个路由逐页巡检 + 知识库评测 UI + 系统设置展示
  3. 针对可疑路径的定向边界探测（提及非成员/不存在用户、重复同步文档源、分享链接缺省有效期、SSE 更新帧、删除会话后公开链接）
- 结果汇总：API 67 通过 / 0 失败 / 5 受外部模型上游不可用阻塞跳过；UI 34 项通过 / 1 项为环境数据（网关日志页展示上游 503） / 0 项应用缺陷；定向探测发现 3 个后端缺陷与 2 个前端体验缺陷。

## 缺陷清单

| 编号 | 级别 | 模块 | 现象与复现 | 根因定位 | 状态 |
| --- | --- | --- | --- | --- | --- |
| BUG-01 | 中（信息泄露/通知注入） | 协作聊天 / 通知中心 | 在会话中发送聊天消息并 `mentions` 一个**非会话成员**的用户 id（甚至是不存在的用户 id），该用户仍会收到 `mention` 站内通知，通知内容包含消息正文与会话 id（`sessionId`），但其访问该会话返回 404。实测：非成员通知 1 条，内容「秘密消息，提及非成员 @…」，访问会话 404；不存在的 id 987654321、负数 id 返回 200。 | `ChatService.notifyMentions` 只做了正数/自己/去重判断，未校验目标是否为会话成员；`normalizeMentions` 也不校验 id 是否存在。 | 已修复并线上验证（`1a05bf3a`） |
| BUG-02 | 中（数据重复） | 知识库 Phase 3 | 对同一 `http-json` 文档源连续同步两次，知识库出现两份同名文档（`探针源文档.md` × 2），检索结果重复、文档列表不断膨胀。 | `KnowledgeService.syncSource` 每次无条件调用 `uploadDocument` 新增文档，没有按来源/文件名去重或替换。 | 已修复并线上验证（`1a05bf3a`） |
| BUG-03 | 低（契约/文档不一致） | 公开分享链接 | `POST /sessions/{id}/share-links` 请求体为 `{}` 时创建成功且 `expiresAt=null`（永久有效），但 `spec/api/api.md` 与 ADR-0037 写的是「1~8760 小时，默认 24」。 | 代码语义为「留空永久有效」并写在错误提示中，规格文档未同步。 | 已修复（`1a05bf3a` 同步 spec/ADR 口径，代码语义保持「缺省永久有效」） |
| BUG-04 | 低（文案失实） | 工作台分享弹窗 | 浏览器禁用剪贴板权限时点击「生成分享链接」，链接成功生成并展示，但提示标签仍显示「已生成并复制」，实际未复制。 | `ShareModal.createShareLink` 捕获了剪贴板异常但仍固定显示「已生成并复制」。 | 已修复并线上验证（`1a05bf3a`） |
| BUG-05 | 低（状态残留） | 管理端知识库页 | 先对知识库 A 运行召回评测，再点击知识库 B 的「管理文档」，A 的评测结果（指标与用例列表）仍显示在 B 的文档面板下。 | `KnowledgePage` 切换 `knowledgeBaseKey` 时未重置 `evalResult`（以及文档源输入框内容）。 | 已修复并线上验证（`1a05bf3a`） |

## 环境阻塞（非 rc.3 缺陷）

- ENV-01：模型路由网关所有上游返回 HTTP 503/502（`所有上游均不可用` / `没有可用的路由或 Key`），导致线上依赖真实模型调用的检查点无法完成：Run 终态 COMPLETED、ASSISTANT 消息、`regenerate` 成功、跨工作区 Run 完成、`html_widget` 真实工具调用。相关权限、initiator、senderId、Run SSE（含失败终态 `run.finished`）、反馈等不依赖模型成功的部分均已通过；模型成功链路由本地集成测试（Scripted Model / fake ACP）覆盖。管理端 `/admin/gateway` 页面展示的「HTTP 503/502」文本来自调用日志/提供方状态，亦源于同一环境问题。

## 已通过的主要检查（摘要）

- 认证：错误密码 401、登录/me、退出后 401、SSO 提供方列表。
- 管理端 28 个只读接口 200；平台设置含 `features.code-sandbox`/`tools.progressive`/`skills.progressive`/`knowledge.queryRewrite`/`knowledge.rerank` 且默认关闭。
- 协作角色矩阵：Viewer 只读（聊天/Run/撤回均 403）、Participant 仅本人消息编辑/撤回与不可管理上下文、Editor 可撤回他人消息/rewind/fork/regenerate、Owner 专属分享与删会话；移除成员后 404；改角色生效。
- 聊天编辑/撤回：空内容 400、他人编辑 403、已撤回不可编辑、撤回 payload `recalled:true`、不写入 `messages`、SSE 更新帧以 `session.event` 下发同一事件 id（实测收到 `recalled` 更新帧）。
- 通知：会话共享与 @提及写入通知、未读数、单条已读、全部已读。
- 公开分享：token 明文仅返回一次、列表不回明文、公开视图无 userId/members/ownerUserId、无效/撤销/会话删除后 404、非法有效期 400。
- 会话 SSE：`presence.updated` 与实时 `session.event` 收到新消息、未登录 401。
- ACL：默认放行 → DENY ROLE MEMBER 后 `/agents` 隐藏且创建会话 403、ADMIN 不受影响、普通成员访问 ACL 接口 403、撤销恢复。
- 跨工作区：目录 `scope=all`、共享会话出现在列表、可读可聊天、未绑定文件下载 404、Run 的 `initiator_user_id`/`senderId` 归属成员。
- 知识库：上传索引、检索、召回评测（recall=1、mrr=1）、`http-json` 文档源登记/同步/检索命中/删除、长期记忆增删。
- MCP 网关：工具列表/刷新；OpenAPI 源内网地址被 SSRF 拦截；非 openapi 源 `PUT /tools` 400。
- 浏览器 UI：通知铃铛打开；对成员发言/编辑/撤回/扩展「复制」；分享弹窗跨工作区开关与公开链接生成/只读页/撤销/失效提示；管理端 17 页无报错；知识库面板与评测 UI 正常；设置页显示 5 个 rc.3 新设置项。

## 修复与复验记录（2026-12-25）

- 修复提交：`1a05bf3a fix(rc3): restrict mention notifications to session members, dedupe source sync docs and UI state fixes`（已推送 `origin/rc3`）
- 线上部署：quick-server 备份时间戳 `20261225101453`（jar + web + admin），`plugento.service`/`plugento-mcp-gateway.service` active。
- 后端回归：`Rc3ExtrasIntegrationTest`（新增 BUG-01/BUG-02 回归断言）、`KnowledgeIntegrationTest`、`SessionCollaborationIntegrationTest` 全绿；全量 `plugento-app` 57 个集成测试 BUILD SUCCESS。前端 `pnpm test` 44/44、`pnpm -r build` 与 `bundle:check` 通过。
- 线上复验：
  - BUG-01：同脚本复测，@ 非会话成员通知数 1 → 0，非成员访问会话仍 404；@ 会话成员通知仍正常（API 回归「@提及通知」通过）。
  - BUG-02：连续同步两次 `SYNCED/SYNCED`，文档数 2 → 1（`探针源文档.md`）。
  - BUG-04：禁用剪贴板后生成公开链接，标签显示「已生成，请手动复制」，链接正常展示可撤销。
  - BUG-05：知识库 A 运行评测显示 Top1/MRR → 切到知识库 B 后评测结果已清空。
  - 线上 API 全功能回归复跑：72 检查点，67 通过、0 失败、5 项仍为 ENV-01 模型上游 503 阻塞。
