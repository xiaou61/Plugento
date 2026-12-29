# 术语表

| 术语 | 英文 / 标识 | 含义 |
| --- | --- | --- |
| 微内核 | Kernel | 只定义稳定契约、槽位注册、Run 状态机、ToolGateway、ModelGateway、审计/追踪编排，不依赖任何 builtin 实现 |
| 槽位 | Slot / SlotType | 14 个可替换能力接口：HARNESS、MCP_HOST、TOOL_PROVIDER、MODEL_PROVIDER、CONTEXT、CHANNEL、TRIGGER、EXECUTOR、FILE_STORAGE、POLICY、IDENTITY、EXTENSION_SOURCE、TELEMETRY、UI |
| 槽位绑定 | capability_bindings | 工作区级别把某个槽位指向某个已登记实现（`SlotRegistry` 当前实现 + DB 记录） |
| 扩展 | Extension | 内置扩展或本地/zip 插件；工具有 `plugin.json` 清单，插件进程实现 MCP stdio 或 HTTP |
| 插件 | Plugin | 通常指 `plugins/<id>/` 的第三方工具插件，kind=`tool-plugin`，通过 MCP 暴露工具 |
| 工具 | Tool | 插件/扩展暴露给模型的函数，名称统一为 `{extensionId}__{toolName}` |
| Agent | Agent Profile | 可配置的智能体：图标、名称、分类、系统提示词、模型 Profile、技能组合、默认/启停 |
| Agent 市场 | Agent Market | 管理端页签：工作区 Agent 卡片 + 内置 Agent 模板市场（可一键安装） |
| 技能 | Skill | Agent 可组合的提示词能力：插件内置技能（`skills/*.md`）或 DB 自定义技能；支持技能模板市场 |
| 技能组合 | skill_keys_json | Agent Profile 上绑定的技能 key 列表，运行时与本次临时选择的技能合并去重后注入系统提示词 |
| 提示词模板 | Prompt Template | 提示词库中的可复用系统提示词：版本化（草稿/线上）、变量 <code v-pre>{{name}}</code>、片段引用 <code v-pre>{{> key}}</code>；Agent、定时任务、Webhook 触发器与工作流步骤均可引用（ADR-0060） |
| 片段引用 | <code v-pre>{{> key}}</code> | 在提示词内容中嵌入另一提示词模板的线上版本内容，最多 5 层、禁止循环 |
| 会话 | Session | 用户与所选 Agent 的对话，默认按 workspace/user 归属；rc.3 起可通过 `session_members` 分享给同工作区成员，支持统一分页 |
| 会话角色 | Session Role（OWNER / EDITOR / PARTICIPANT / VIEWER） | rc.3 会话访问角色：Owner 即 `sessions.user_id`；其余存 `session_members`。决定能否聊天、给 Agent 发消息、确认/取消 Run、管理上下文与分享（ADR-0034） |
| 发起人 | Initiator / `runs.initiator_user_id` | 触发某次 Run 的实际成员（或定时/Webhook/企微触发创建者）；rc.3 起个人记忆注入、工具 `userId` 与用户配额均按发起人计算，不再取会话所有者 |
| 在场 | Presence | rc.3 会话在线状态：持有该会话 SSE 连接即视为在场，断开即离开，不落库 |
| 人类聊天消息 | `CHAT_MESSAGE` | rc.3 会话内成员之间互发的展示消息：写 `session_events` 并推送会话 SSE，不建 Run、不进 `messages`，仅以未读 `<chat>` 摘要注入下一次给 Agent 的输入 |
| 运行 | Run | 一次用户消息或触发器触发的 Agent 执行，状态 PENDING/RUNNING/WAITING_CONFIRMATION/COMPLETED/FAILED/CANCELLED（排队 QUEUED） |
| 步骤 / Span | RunStep / TraceSpan | Run 内的 LLM_CALL、TOOL_CALL、OTLP_SPAN 等过程单元，含耗时、状态、摘要 |
| 确认策略 | PolicyProvider | 判断工具调用是否需要人工确认；默认 trusted（builtin/verified 只读自动执行），另有严格策略 |
| 产出文件 | Artifact | 工具写入 `PLUGENTO_ARTIFACT_DIR` 并在结果中声明的文件，登记到 `files(kind=ARTIFACT)` |
| 运行底座 | Runtime Base / runtime_kind | AgentProfile 的执行底座选择：`NATIVE` 为 Plugento 内置 Harness；其他值为 `agent_runtimes.runtime_key`（如 `claude-code` / `codex` / `pi`），由外部 Agent 模块在 Docker 沙箱中执行 |
| 外部 Agent | External Agent | 运行底座非 `NATIVE` 的 Agent（如 Claude Code / Codex / Pi），经 `plugento-external-agent` 可选模块以 ACP + Docker 云端沙箱接入，不使用 14 槽位 |
| 连接器 / 底座配置 | agent_runtimes | 一条运行底座定义：`runtime_key`、ACP 启动命令、Docker 镜像、权限档、env/secretEnv、启停；模块开启时自动补齐 `claude-code`/`codex`/`pi` |
| 沙箱 | Sandbox（LOCAL / DOCKER） | 外部 Agent 执行环境（`SandboxBackend` 契约的可插拔后端）：LOCAL 为受信任本机进程（最小环境变量 + 独立工作区），DOCKER 为隔离容器（只挂工作区与状态目录、资源与权限限制）；OpenSandbox 等远程后端为后续可选实现 |
| 代码执行 | Code Execution（`python_run`） | NATIVE Agent 的可选工具：`plugento-code-sandbox` 模块在按 Run 隔离的本地 Docker Python 容器中执行模型生成的代码（无网络、无宿主挂载、降权），默认每次调用需确认 |
| ACP | Agent Client Protocol | 外部 Agent 与客户端之间的 JSON-RPC 2.0 stdio 协议（initialize / session/new / session/prompt / session/update / session/request_permission / session/cancel） |
| 操作审计 | Audit Log | `audit_logs` 记录登录/刷新/退出与所有带 `@AuditAction` 的管理写操作，含脱敏请求参数与 before/after 变更 |
| 运行追踪 | Run Tracing | `trace_runs/trace_spans/trace_events`，热路径异步入队、Redis Streams 消费、MySQL 追踪库批量写，支持采样、OTLP、7/30/90 保留 |
| OTLP | OpenTelemetry Protocol | 对外追踪接入协议：HTTP JSON、HTTP Protobuf（`POST /v1/traces`）与 gRPC（4317） |
| Trace ID / Span ID | trace_id / span_id | 一次 Run 的确定性 32 位 hex trace_id（runId 16 进制补零），16 位随机 span_id |
| 元仓库 | Meta-Repo / Spec Warehouse | `spec/` 目录，作为长期维护的设计/契约/决策/实现过程真源 |
| ADR | Architecture Decision Record | `spec/adr/` 下的一次架构决策记录 |
| 渐进披露 | Progressive Disclosure | rc.3 可选能力（默认关闭）：`tools.progressive` 让 NATIVE Run 初始只下发常驻工具 + 工具目录，按需 `tool_search`/`tool_describe` 展开 schema；`skills.progressive` 让未点名绑定技能只注入大纲、按需 `skill_read` 读章节（ADR-0035） |
| 意图与澄清 | Intent & Clarification（`plugento-intent`） | v2-A/B/C 已落地（rc.4，默认关闭，ADR-0044）：`intent.clarify=true` 时向 NATIVE Run 提供内置只读工具 `ask_user_question` 与 ≤100 tokens 澄清指引，由主模型自己决定是否澄清；`intent.fastPath` / `intent.embeddingRoute` 提供规则 / Embedding 快路提示（补充进指引）；`intent.shadow=true` 时才保留 v1 默认模型影子信号（`ContextAugmenter` name=`intent`，仅写 Trace `context.augmented`，不注入）；无数据表、无新接口 |
| 软澄清 | Soft Clarification | 意图与澄清 v2（ADR-0044）的澄清形态：主模型调用 `ask_user_question` 提出澄清问题后正常结束本轮 Run，用户回答作为下一条 user 消息创建新 Run，复用现有会话/渠道；与写操作确认（`ConfirmationGate`/`confirmation.required`）无关，不新增 Run 状态 |
| 内联澄清工具 | `ask_user_question` | ADR-0044 的内置只读工具：入参 `questions[1..intent.maxClarifyQuestions]`，每条 `{header?, question, options?[{label, description?}], multiSelect?}`；工具调用走现有工具事件/Trace；Web 渲染澄清问题卡片（选项按钮/多选/自由文本），企业微信渲染为文本 + 编号并支持编号回复映射；同一 Run 第二次调用被拒绝 |
| 工作流编排 | Workflow Orchestration（`plugento-workflow`） | rc.4 可选模块（`features.workflow` 默认关闭，ADR-0045）：固定步骤串行的多 Agent 流程，步骤为 `agent`（调用指定 AgentProfile，<code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code> 模板）或 `approval`（人工审批节点）；每个 agent 步骤以触发者身份创建独立会话并起普通 Run，复用确认、配额、审计与 Trace；与 Run 状态机、确认门无关 |
| OpenSandbox 沙箱后端 | OpenSandbox Backend（`OPENSANDBOX`） | rc.4 可选远程沙箱后端（ADR-0036 A2/B2，默认仍 DOCKER / 本地 Docker）：外部 Agent 每会话复用 OpenSandbox 沙箱并经镜像内置 ACP WebSocket 桥通信；代码执行 `runtime=opensandbox` 时按 Run 复用 Code Interpreter 沙箱与 Python Jupyter 上下文；需配置 `PLUGENTO_*_OPENSANDBOX_URL` |

- **IM 渠道（IM Channel）**：钉钉 / 飞书单聊机器人双向渠道（rc.4，ADR-0046），回调验签/解密、消息触发 Run、文本确认与澄清编号问答。
- **SCIM 2.0 入站同步**：外部 IdP 通过 `/api/v1/scim/v2/Users` 与 `/Groups`（Bearer SCIM 令牌）推送用户与组织组（rc.4，ADR-0047）。
- **组织级策略模板**：一组白名单平台设置键值，可一键应用到当前工作区并写审计（rc.4，ADR-0047）。
- **Agent 评测中心**：评测集 + 用例 + 真实 Run 回归，按 CONTAINS/EXACT/REGEX 统计通过率与平均耗时（rc.4，ADR-0049）。
- **插件草稿生成**：受控模板生成 MCP 工具插件 manifest/server.py 并走现有 zip 安装链路（rc.4，ADR-0050）。
- **工作流条件分支**：工作流 `condition` 步骤按 <code v-pre>{{input}}/{{previous}}</code> 字符串比较向后跳转 `trueStep/falseStep`（rc.4，ADR-0051）。
