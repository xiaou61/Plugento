# ADR-0030 · 会话事件流（journal）、单会话串行排队与上下文生命周期

- 状态：Accepted
- 日期：2026-12-22
- 相关：[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[frontend/ux.md](../frontend/ux.md)、[ADR-0028](ADR-0028-external-agent-acp-session-resume.md)

## 背景

外部底座引入 `session/load` 后，agent 侧的“工作记忆”能跨轮续上了，但 Plugento 自己的会话记录仍只有 `messages` 里的用户/最终回答：思考、计划、工具调用与输出只在运行时的 SSE 临时渲染，重载/切回即消失；`session/load` 失败时的降级 prompt 仍是固定 20 条 × 6000 字的历史拼接；同一会话接口层允许并发发起多个 Run，会共享同一个底座状态目录与 ACP 会话；超时直接杀容器、服务重启后遗留 `RUNNING` 无人处理；会话也缺少清空/压缩/回退/分叉/搜索等基本操作。参考 Orca 的设计：Orca 用自有 journal（SQLite）记录完整对话与工具过程用于恢复/搜索/分叉，同时把底座原生会话作为 agent 工作记忆，两者职责分离。

## 决策

1. **会话事件流 `session_events` 作为展示与恢复真源**：新增迁移 `V20261222190000__session_events.sql`；事件类型 `USER_MESSAGE`（payload 带 `messageId`）、`ASSISTANT_MESSAGE`（`partial` 标记失败保留）、`THOUGHT`、`PLAN`、`TOOL_CALL`、`TOOL_RESULT`（截断输出 ≤4000 字）、`NOTICE`（resume/reset/clear/compact/cancelled/interrupted/error）、`CONTEXT_BOUNDARY`、`QUEUED_MESSAGE`。`SessionDetail` 返回 `events[]` 与 `activeRunId`；前端 `SessionTimeline` 据此恢复时间线并支持引用展示、回退与分叉；旧会话无事件时回退按 `messages` 渲染。
2. **Harness 归一化事件扩展**：`HarnessEvent` 新增 `ThoughtDelta`、`PlanUpdated(entries)`、`Notice(kind,message)`，`ToolFinished` 带 `output`；`DefaultHarnessEngine` 也开始上报工具调用/结果，`AcpExternalClient` 映射 `agent_thought_chunk`/`plan`/`tool_call_update` 内容并上报 `resume`/`reset` 通知。SSE 新增 `thought.delta`、`plan.updated`、`notice`，`tool.finished` 带 `output`。
3. **降级 prompt 由事件流按预算重建**：内核在启动非 NATIVE Run 时从 `session_events` 重建当前上下文（`CONTEXT_BOUNDARY` 截断旧事件，工具调用/结果以摘要行纳入），经 `ContextBudget.fitHistory`（默认 128k 窗口）裁剪后通过 `AgentExecutionRequest.fallbackPrompt` 传给外部模块；只有 1 条用户消息时保持原文，其余按 `用户：`/`助手：` 格式。
4. **同会话单写者与排队**：`POST /sessions/{id}/runs` 在会话存在 `PENDING/RUNNING/WAITING_CONFIRMATION/QUEUED` Run 时创建 `QUEUED` Run 与 `QUEUED_MESSAGE` 事件（附件已绑定）；当前 Run 终态（COMPLETED/FAILED/CANCELLED）后内核按 id 拉起下一条 `QUEUED`；Run 真正开始时删除 `QUEUED_MESSAGE`、按当时顺序写入 `USER` 消息与 `USER_MESSAGE` 事件，保证消息/事件顺序与执行顺序一致；取消排队 Run 删除 `QUEUED_MESSAGE` 并写 `NOTICE(cancelled)`。`SessionDetail.activeRunId` 指向最早未终态 Run（优先运行中）供前端重连与衔接下一条。
5. **超出/重启收尾**：外部运行超时先发 ACP `session/cancel` 等待 1.5s 落盘宽限再销毁容器，且终态事件在容器销毁后才上报，避免下一条排队 Run 与旧容器竞争同一状态目录；`cancelRun` 先终止执行句柄再收尾和调度下一条。应用启动（`ApplicationReadyEvent`）时把遗留 `PENDING/RUNNING/WAITING_CONFIRMATION` 标为 `FAILED/INTERRUPTED` 并写 `NOTICE(interrupted)`，遗留 `QUEUED` 重新调度。
6. **上下文生命周期**：`sessions.context_clear_message_id` 记录原生消息历史边界。`POST /sessions/{id}/context/reset` 追加 `CONTEXT_BOUNDARY(reason=clear)` 并更新边界；`compact` 先用模型生成摘要、追加 `CONTEXT_BOUNDARY(reason=compact, summary)`、写入 `【此前对话摘要】` 消息并更新边界；`rewind` 删除指定事件之后的事件/消息并按最近边界恢复边界值；三者均调用 `AgentExecutionPort.resetSession` 丢弃外部 ACP 绑定；`fork` 复制消息/事件到新会话并重映射 `messageId`；`search` 用 `LOCATE` 在标题/消息/事件载荷中做子串搜索。会话删除时取消未终态 Run、删除消息与事件，并调用 `AgentExecutionPort.deleteSession` 清理外部映射、工作区与状态目录。

## 后果

- 正面：刷新/切换/重启后完整看到思考、计划、工具过程与结果；外部底座失忆时按事件流预算降级而不是硬截断；同会话不会并发写坏底座状态；超时/取消/重启都有可解释的终止通知；支持清空、压缩、分叉、回退和历史搜索。
- 代价：`session_events` 会随对话增长（工具输出截断 4000 字），需要后续清理策略；`compact` 依赖默认模型配置，无模型时返回 400；排队消息取消只支持接口/前端队列卡片，不支持运行中 Steer；删除会话会同时删除工作区文件，不可恢复。
- 约束：前端时间线以事件流为准，旧会话无事件时回退到 `messages`；`GET /sessions/{id}` 仍返回 `messages` 以兼容纪要/摘要等既有逻辑。

## 备选方案与否决原因

- 只把工具调用写入 `run_steps`/Trace：Trace 是异步追踪库且前端会话页不读取，无法支撑重载恢复与降级 prompt，否决。
- 前端本地缓存运行事件：刷新即丢失且无法跨设备恢复，否决。
- 接口层直接拒绝同会话并发（409）而不排队：体验上无法连续发送，且与 Orca 的排队语义不符；仍保留后端单写者约束并由 `QUEUED` 承载排队。

## 参考

- `backend/plugento-app/src/main/resources/db/migration/V20261222190000__session_events.sql`
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`
- `frontend/apps/web/src/SessionTimeline.tsx`、`frontend/apps/web/src/features/chat/useChatSession.ts`
- `backend/plugento-app/src/test/java/io/github/xiaou61/plugento/SessionJournalIntegrationTest.java`
