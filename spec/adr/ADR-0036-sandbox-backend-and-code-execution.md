# ADR-0036 · 沙箱后端可插拔与代码执行可选模块（A1/B1）

- 状态：Accepted（A1/B1 已落地 2026-12-24；A2/B2 OpenSandbox 可选后端已落地 2026-12-27，目标版本 `0.0.1-rc.4`）
- 日期：2026-12-24
- 相关：[agents/agents-and-skills.md](../agents/agents-and-skills.md)、[architecture/overview.md](../architecture/overview.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0010](ADR-0010-external-agents-runtime-and-sandbox.md)、[ADR-0012](ADR-0012-agent-runtime-base-docker-sandbox.md)

## 背景

外部 Agent 的运行沙箱原本由 `SandboxLauncher` 硬编码 `LOCAL` / `DOCKER` 两种模式（`docker run --rm -i` 每次 Run 起一个容器），既没有可插拔接口，也没有给自建（NATIVE）Agent 的代码执行能力。rc.3 的沙箱方向讨论确定「**轻量默认 + OpenSandbox 可选**」：默认部署必须保留轻量实现（外部 Agent 的 `DOCKER`、自建 Agent 的本地 Docker Python 容器），OpenSandbox（远程后端 / Code Interpreter）与 Monty 等作为后续可选后端，不进入默认部署前提。本次先落地 A1（外部 Agent 沙箱后端接口抽取，行为不变）与 B1（`plugento-code-sandbox` 可选模块 + `python_run` + 本地 Docker Python 执行后端）。

## 决策

1. **外部 Agent 沙箱后端可插拔（A1）**：`plugento-external-agent` 的 `sandbox` 包新增 `SandboxBackend`（`id`/`available`/`open`/`deleteSessionData`）、`SandboxSession`（`writeFile`/`start`）、`SandboxProcess`（`stdout`/`stdin`/`stderr`/`cwd`/`alive`/`destroy`）与 `SandboxSpec(workspaceId, sessionId, runId, image)`；`SandboxLauncher` 改为按 `agent_runtimes.sandbox_mode` 选择已注册后端，默认注册 `LocalSandboxBackend` 与 `DockerSandboxBackend`（原参数、隔离、挂载与清理逻辑原样搬迁）。`ExternalAgentService` 只依赖 `SandboxSession`/`SandboxProcess` 与流，`AcpExternalClient` 不感知后端；`/api/v1/admin/external-agents/status.sandboxModes` 与模式校验由已注册后端动态生成；删除会话走 `SandboxLauncher.deleteSessionData`。后续 OpenSandbox 等远程后端只需新增 `SandboxBackend` 实现。
2. **代码执行可选模块（B1）**：新增 Maven 模块 `plugento-code-sandbox`（仅依赖 `common`、`kernel-api`，已加入 `ModularityTest` 与 `app` 装配）。模块 Bean 常驻，`PlatformModule` 声明 id/能力 `code-sandbox`、无管理菜单、`featureKey=features.code-sandbox`（默认值来自 `PLUGENTO_CODE_SANDBOX_ENABLED=false`，管理端「系统设置」可覆盖；无新增数据表与 REST 接口）。`PlatformSettingsService` 增加功能开关项 `features.code-sandbox`。
3. **`python_run` 工具**：`CodeSandboxToolProvider implements ModuleToolProvider`（`extensionId=code-sandbox`、`TrustLevel.BUILTIN`、`requiresPluginGrant=false`、`available(ws)=features.code-sandbox`）提供 `python_run{code, timeoutSeconds?}`，`ToolDescriptor` 标 `readOnly=false`、`destructive=false`，默认 `TrustAwarePolicyProvider` 下每次调用都走工具确认卡；调用经 `ToolGateway` 写 Trace/事件并受 `ArtifactCollector` 约束（B1 不声明产物）。不注入平台密钥、用户 token 或 LLM 配置。
4. **首版运行时：本地 Docker Python 沙箱**：`CodeSandboxRuntime` 接口 + `DockerCodeSandboxRuntime` 实现。按 `(workspaceId, runId)` 懒启动一个 `docker run --rm -i` 容器：`--network none`、无宿主挂载、`--cap-drop ALL`、`--security-opt no-new-privileges`、`--cpus 1 --memory 512m --pids-limit 128`、tmpfs `/tmp` 与 `/workspace` 各 64m、默认镜像 `python:3.12-slim`；容器内常驻 Python 执行循环（逐行 JSON 请求/响应），同 Run 内多次 `python_run` 共享变量与导入。单次超时默认 10s、最大 60s，超时销毁容器（下一次调用重建干净环境）；stdout/stderr 各自截断默认 20000 字符（上限 200000）并在结果中提示；后台回收线程每 5s 检查容器存活、30 分钟寿命以及通过 `RunAdminApi.list` 判断 Run 是否仍为 `PENDING/QUEUED/RUNNING/WAITING_CONFIRMATION`，非活跃即 `docker rm -f`；应用关闭时清理全部容器。
5. **轻量默认 + OpenSandbox 可选（A2/B2 已落地 2026-12-27）**：默认后端仍为 DOCKER / 本地 Docker Python 后端（零变化），OpenSandbox 作为可选远程后端，不进入默认部署前提。
   - **A2（外部 Agent 远程沙箱）**：`OpenSandboxBackend`（id=OPENSANDBOX，仅配置 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL` 后可用，`/status.sandboxModes` 与管理端沙箱模式选项动态出现）；每个 Plugento 会话复用一个 OpenSandbox 沙箱（metadata 标注 workspace/session/kind，TTL 创建与每次 open 续期，沙箱丢失自动重建，删除会话时销毁）；沙箱 entrypoint 启动镜像内置的 Node ACP WebSocket 桥（`docker/agent-runtime/plugento-acp-ws-bridge.mjs`，默认端口 18765），附件经 execd 文件 API 上传到 `/workspace`，每 Run 将命令与环境写入 `/workspace/.plugento-acp.json`（mode 600）后经 `use_server_proxy=true` 的 WebSocket 端口桥按「一行一条 JSON-RPC」收发，stderr 以 `\u0001` 前缀帧分流回 `SandboxProcess.stderr()`；`destroy()` 关闭 WS 由桥回收底座进程。连接配置为 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL/API_KEY/BRIDGE_PORT/CPU/MEMORY/TIMEOUT_SECONDS`。
   - **B2（OpenSandbox Code Interpreter）**：`OpenSandboxCodeSandboxRuntime`（`plugento.code-sandbox.runtime=opensandbox` 时由 `@Primary` 选择器选用，默认仍 docker）；按 `(workspaceId, runId)` 懒创建并复用 OpenSandbox 沙箱 + Python Jupyter 上下文（`POST /code/context` + `POST /code` SSE 解析 stdout/stderr/result/error），Run 结束/超时/30 分钟寿命销毁沙箱，输出截断沿用 `maxOutputChars`，超时销毁并返回 TimeoutError；配置为 `PLUGENTO_CODE_SANDBOX_RUNTIME/OPENSANDBOX_URL/API_KEY/IMAGE/CPU/MEMORY/TIMEOUT_SECONDS`。
   - **共用约束**：二者都手写最小 `java.net.http` REST 客户端（不引入官方 SDK/sidecar），鉴权头 `OPEN-SANDBOX-API-KEY`；execd 端点经 `GET /v1/sandboxes/{id}/endpoints/{port}?use_server_proxy=true` 解析并带端点 headers。Monty sidecar 与 Code Mode（B3）仍为后续可选后端。

## 后果

- 正面：外部 Agent 沙箱从硬编码变为契约分发，A1 行为与配置零变化（现有 LOCAL 集成测试覆盖主链路）；自建 Agent 获得默认关闭、按 Run 隔离、无网络无宿主挂载的轻量代码执行能力；`python_run` 自然复用统一确认卡、Trace 与事件链；不引入 OpenSandbox 等外部服务即可满足默认部署。
- 代价：新增一个 Maven 模块与一组沙箱接口；`python_run` 需要应用主机可用 Docker（`PLUGENTO_CODE_SANDBOX_DOCKER_COMMAND`/镜像可配），运行环境依赖宿主机 Docker daemon；超时后销毁容器会丢失同 Run 变量（由下一次调用重建）；后台回收需要查询 `RunAdminApi`，多实例部署下容器只在执行它的实例本地可见（与现有单实例前提一致）。
- 约束：`python_run` 只对 NATIVE Agent 生效；默认不注入平台凭据、不挂载宿主目录、默认 `--network none`；容器内执行用户代码可消耗 CPU/内存，受容器 cgroup 限制；输出截断后再回传模型与 Trace，避免撑爆上下文；`features.code-sandbox` 关闭时工具对模型不可见/不可调用。

## 备选方案与否决原因

- 每次 `python_run` 起独立无状态容器（或复用外部 Agent 的每 Run 容器）：实现更简单，但同 Run 内不能共享变量/导入，不符合「按 Run 隔离」的已拍板语义，否决。
- 复用 `plugento-external-agent` 模块承载代码执行：运行底座与代码执行模块开关/生命周期不同，且外部模块是部署级默认关闭，耦合后无法独立启用且混淆概念，否决。
- 首版直接采用 OpenSandbox Code Interpreter：需要额外部署 OpenSandbox server/execd/egress 与约 10.5GB 镜像，对默认轻量部署过重；已单独验证可行，改为可选后端，否决作为首版。
- 首版采用 Monty sidecar：Java 无官方绑定、OSS 无生产 server，且仅支持 Python 子集、无第三方库与文件系统，不适合完整数据分析，后置为纯计算 / Code Mode 候选，否决。

## 参考

- [spec/agents/agents-and-skills.md](../agents/agents-and-skills.md)、[spec/architecture/overview.md](../architecture/overview.md)、[spec/operations/security-and-config.md](../operations/security-and-config.md)、[spec/api/api.md](../api/api.md)
- 专题讨论稿：`.agent/topics/agent-runtime-sandbox.md`（A1/B1、OpenSandbox 测试验证记录）
- 外部 Agent 原有决定：[ADR-0010](ADR-0010-external-agents-runtime-and-sandbox.md)、[ADR-0012](ADR-0012-agent-runtime-base-docker-sandbox.md)、[ADR-0028](ADR-0028-external-agent-acp-session-resume.md)
