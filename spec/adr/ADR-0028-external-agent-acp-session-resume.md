# ADR-0028 · 外部 Agent ACP 会话恢复与多轮记忆

- 状态：Accepted
- 日期：2026-12-22
- 相关：[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[architecture/data-model.md](../architecture/data-model.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0012](ADR-0012-agent-runtime-base-docker-sandbox.md)、[ADR-0013](ADR-0013-model-picker-and-agent-runtime-image.md)

## 背景

外部运行底座（Claude Code / Codex / Pi）每个 Run 都是新的 `docker run --rm` 容器并调用 `session/new`，只把最近 20 条落库消息（每条截断 6000 字）拼成一段扁平 prompt；ACP 的 `thought`/`plan` 不落库，工具调用过程也不在历史里。用户在真实会话里看到：上一轮做了什么、想过什么，下一轮助手完全不记得；加上一次运行 600 秒超时被杀后部分输出也不落库，体验上是“一下全没了”。[agents-and-skills.md](../agents/agents-and-skills.md) §7 原先明确把多轮 ACP 会话恢复列为暂缓项。

实测镜像 `plugento-agent-runtime:latest` 内三个适配器（`@zed-industries/claude-code-acp`、`@agentclientprotocol/codex-acp`、`pi-acp`）都在 `initialize` 返回 `agentCapabilities.loadSession=true` 并实现 `session/load`；它们的会话文件都写在容器 `/root` 下（`~/.claude`、`~/.codex`、`~/.pi`，wrapper 脚本里同样写死 `/root` 路径）。

## 决策

1. **持久化 ACP 会话映射**：新增迁移 `V20261222180000__external_agent_sessions.sql`，表 `external_agent_sessions(session_id PK, workspace_id, runtime_key, acp_session_id, created_at, updated_at)`，由外部 Agent 模块的 `ExternalAgentSessionMapper` 读写。只有 `runtime_key` 与当前底座一致时才尝试恢复；切换底座视为无映射。
2. **跨 Run 保留底座状态目录**：`SandboxLauncher.stateDir(workspaceId, sessionId)` 创建宿主目录 `ws-<workspaceId>/agent-state/s-<sessionId>`（POSIX 权限 0700），DOCKER 模式额外挂载到容器 `/root`，`--rm` 后 `~/.claude`/`~/.codex`/`~/.pi` 会话文件仍在；LOCAL 模式沿用宿主 HOME（仅供内部/测试）。挂载 `/root` 而不是自定义 HOME，是为了兼容现有镜像里写死 `/root` 的 wrapper 脚本，无需重建镜像。
3. **`session/load` 恢复与回退**：`AcpExternalClient` 在 `initialize` 后，若存在映射且 `agentCapabilities.loadSession=true` 则调用 `session/load{sessionId, cwd, mcpServers}`；恢复期间（`session/prompt` 之前）收到的重放 `session/update` 一律忽略，不映射为工作台消息/工具卡片；恢复成功后只发送本轮最新用户消息（`buildResumePrompt`，含附件提示），不再重复拼历史。若 `session/load` 返回 JSON-RPC 错误（`ACP error:`，如会话文件缺失/不支持），自动回退 `session/new` 并用原有 `buildPrompt` 扁平历史 prompt；进程异常/超时/取消不吞掉，直接按失败处理。新建或恢复拿到的 `acpSessionId` 立即 upsert 回映射。
4. **失败运行保留部分回答**：Run `FAILED`/`CANCELLED` 时也把已通过 `message.delta` 流出的文本落为 `ASSISTANT` 消息（上一轮已实现），保证下一轮 prompt 历史与用户界面都看得到上次做到哪。

## 后果

- 正面：同一会话多轮对话恢复底座原生上下文（工具调用、思考、文件读写记录都在底座会话里）；模型看到的是本轮新消息而不是被截断的扁平历史；恢复失败时行为与旧版一致，不阻断对话。
- 代价：`external_agent_sessions` 与宿主状态目录随会话增长；底座 wrapper 会把自己的 provider 配置（可能含明文 API Key）写进状态目录，依赖宿主 0700 权限与服务器访问控制；删除 Plugento 会话暂不清理映射行与状态目录（工作区目录本来也不清理）。
- 约束：不重建镜像；不支持 `loadSession` 或会话文件丢失的底座自动走回退路径；同一会话并发两个 Run 会共享同一 `/root` 状态目录（工作台 UI 已限制忙时发送，接口层未加锁）。

## 备选方案与否决原因

- 只调大扁平历史窗口（更多条数/更大截断）：仍拿不到工具结果与思考，且易撑爆底座上下文，否决。
- 容器常驻跨轮复用进程：资源占用与故障隔离变差，且与“每 Run 一个沙箱”的隔离模型冲突，否决。
- 自定义 HOME 目录并修改 wrapper 脚本：需要重建并重新分发 `plugento-agent-runtime` 镜像，当前服务器镜像已就绪，否决。

## 参考

- `backend/plugento-external-agent/src/main/java/io/github/xiaou61/plugento/external/acp/AcpExternalClient.java`
- `backend/plugento-external-agent/src/main/java/io/github/xiaou61/plugento/external/sandbox/SandboxLauncher.java`
- `backend/plugento-external-agent/src/main/java/io/github/xiaou61/plugento/external/application/ExternalAgentService.java`
- `backend/plugento-app/src/main/resources/db/migration/V20261222180000__external_agent_sessions.sql`
- `backend/plugento-app/src/test/java/io/github/xiaou61/plugento/ExternalAgentIntegrationTest.java`
