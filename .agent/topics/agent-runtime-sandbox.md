# 专题：Agent 运行沙箱扩展（A 外部 Agent 沙箱后端可插拔 + B 自建 Agent 代码执行 / Code Mode）

> 状态：方向构思 / `0.0.1-rc.3` 追加讨论候选（2026-12-24，讨论稿，未进 `spec/`，未改动已拍板范围）；A、B 两个方向均已展开设计草案；**已拍板（2026-12-24）：轻量默认 + OpenSandbox 可选**——A 保留现有 DOCKER/LOCAL 为默认、B 首版用本地 Docker Python 执行后端，OpenSandbox 只作为可选后端（A 的远程后端、B 的 Code Interpreter）；**B 执行环境粒度 = 按 Run 隔离**；A1 接口抽取先行；OpenSandbox 测试实例已部署并验证基础建箱、Code Interpreter 与 ACP 端口桥（见 §4.8）；**实现进展（2026-12-24）：A1 与 B1 已在工作树实现（见 §4.3/§4.6/§5.5，未提交）；B1 已完成一次真实 Docker 端到端冒烟（见 §5.5）**；其余问题待拍板
> 相关：[rc3-directions.md](rc3-directions.md)、[ADR-0010](../../spec/adr/ADR-0010-external-agents-runtime-and-sandbox.md)、[ADR-0012](../../spec/adr/ADR-0012-agent-runtime-base-docker-sandbox.md)、[ADR-0011](../../spec/adr/ADR-0011-agent-execution-port-and-module-registry.md)

## 1. 起点

1. 用户提问：Plugento 现在的沙箱用的是什么？推文里的 agent 沙箱能不能用？
2. 推文：<https://x.com/Huahuazo/status/2135810671619309721>（2026-12-23）→ 指向 **Monty**（<https://github.com/pydantic/monty>）：Rust 写的极简 Python 解释器，给 LLM 生成的代码做安全沙箱；推文称 monty 0.004ms / docker 195ms / 云沙箱 1000ms+ / pyodide 2800ms，“容器不要，沙箱不要，延迟为零”。
3. 用户希望 rc.3 增加「Agent 运行沙箱相关的扩展」话题，且 **A（外部 Agent 沙箱后端可插拔）与 B（自建 Agent 代码执行 / Code Mode）都要讨论**。

## 2. 现状（代码事实）

Plugento 目前**只有一种运行沙箱**：外部 Agent（Claude Code / Codex / Pi 等 `runtime_kind != NATIVE` 的 Agent）的 Docker 执行沙箱；**自建 Agent（NATIVE）没有代码执行沙箱**，工具只来自 MCP / 知识库等 `ModuleToolProvider`。

### 2.1 A 相关：外部 Agent 执行链路

- `plugento-external-agent` 的 `ExternalAgentService.start()`（`.../external/application/ExternalAgentService.java:276`）：
  - 取底座 `agent_runtimes` 行（`sandbox_mode`、`sandbox_image`、`command_json`、`env_json`、`secret_env_enc`、`permission_mode`）；
  - `SandboxLauncher.workspaceDir(ws, session)` / `stateDir(ws, session)` 确保宿主目录存在，把上传附件逐个复制到工作区；
  - `SandboxLauncher.launch(row, command, workspace, stateDir, runId, env)` → `Launched`（暴露 `Process`、`agentCwd()`、`docker()`、`destroy()`）；
  - `AcpExternalClient` 直接吃 `process.getInputStream()/getOutputStream()` 做 ACP v1 JSON-RPC over stdio；`startStderrReader(process)` 读 stderr 尾部；超时/取消时 `abortTurn()`（`session/cancel`）再 `launched.destroy()`；
  - 会话删除 `deleteSession()` → `SandboxLauncher.deleteSessionDirs()` 删宿主工作区与状态目录。
- `SandboxLauncher`（`.../external/sandbox/SandboxLauncher.java:137`）硬编码 `DOCKER` / `LOCAL`：
  - `DOCKER`（默认，`PLUGENTO_EXTERNAL_DEFAULT_SANDBOX_MODE`）：每次 Run `docker run --rm -i` 一个容器；`--workdir /workspace`；挂载会话工作区 `→ /workspace:rw`、每会话状态目录 `→ /root:rw`（底座 `~/.claude`、`~/.codex`、`~/.pi` 在这里，跨 Run 保留用于 ACP `session/load`）；`--network` 默认 `bridge`；`--cpus 1 --memory 512m --pids-limit 128`；`--cap-drop ALL`、`no-new-privileges`、`--tmpfs /tmp:rw,size=128m`；env 只按 key 注入连接器配置。
  - `LOCAL`：仅开发/测试保留（独立工作区、清空宿主环境，非安全边界）。
- 管理端配置面：`ExternalAgentService.SANDBOX_MODES = [LOCAL, DOCKER]`、`status()` 返回可用模式与 `dockerNetwork`、`normalizeSandboxMode()`/`validateSandbox()` 校验（启用 DOCKER 必须有镜像）；前端「运行底座」页据此渲染沙箱选项。
- 镜像：默认 `plugento-agent-runtime:latest`（`docker/agent-runtime` 内置各 ACP 适配器与 OpenClaude / codex-acp / pi-acp），容器内是完整 Node + CLI 环境，需要访问模型 API。
- 局限：单机 Docker daemon、每 Run 一容器、固定 1C/512M；应用服务器必须装 Docker；容器逃逸可达宿主；多实例无法池化；无微虚拟机隔离、无远程/集群后端、无每租户配额。

### 2.2 B 相关：自建 Agent 工具与确认链路

- 模块机制：`PlatformModule` + `ModuleDescriptor`（id / capabilities / adminMenus / `featureKey`）由 `ModuleRegistry` 汇总，`GET /api/v1/capabilities` 按工作区功能开关过滤；功能开关定义在 `PlatformSettingsService`（如 `features.knowledge`）。
- 工具注入：`ModuleToolProvider`（`extensionId()`、`trustLevel()`、`available(workspaceId)`、`requiresPluginGrant()`、`listTools()`、`invoke(name, argsJson, context)`），由 `BuiltinExtensionsConfiguration.registerBuiltinExtensions()` 循环注册到 `ToolRegistry`（`toolRegistry.register(provider.extensionId(), provider.trustLevel(), provider)`）。
- 参考实现 `KnowledgeToolProvider`：`TrustLevel.BUILTIN`、`available()` 跟 `features.knowledge`、`requiresPluginGrant()` 返回 `false`；工具 `knowledge_search`（readOnly=true，免确认）与 `memory_save`（readOnly=false，走确认）。
- 调用与治理：`DefaultHarnessEngine` → `ToolGateway.invoke(runId, workspaceId, call)`（`ToolGatewayImpl`）：
  - 插件/Agent 授权检查（`requiresPluginGrant` 为 false 时跳过 `pluginAllowed`）；
  - `PolicyProvider.requiresConfirmation()`：默认 `TrustAwarePolicyProvider` = 只有 builtin/verified 的只读工具免确认，**其余（含 builtin 的非只读工具）都要人工确认**；严格策略全部确认；
  - 确认走 `ConfirmationGate` + `confirmation.required` 事件 + Run 状态 `WAITING_CONFIRMATION`；
  - `ToolInvocationContext` 带 `workspaceId / sessionId / runId / toolCallId / userId / agentProfileId`；
  - 自动写 Trace（`TOOL_CALL` span）、`tool.started/finished` 事件、收集 `ArtifactRef`（非错误时由 `ArtifactCollector.collect` 落产物）。
- 其他易混概念：R3-6「交互式沙箱 HTML 产物」是**浏览器端独立 origin iframe**，与进程/代码执行沙箱不是一回事；公司另一项目用的 **OpenSandbox** 不在 Plugento 仓库里（`grep -i opensandbox` 无命中），但公司已有 OpenSandbox 运维经验（见 §4.4）。

## 3. Monty 调研（推文主角）

- Pydantic 开源的 MIT 项目（Rust）：**语言级** Python 3.15 子集解释器，不是 OS 级沙箱（无容器、无 seccomp、无 VM）。官方绑定：Python（`pydantic-monty`）、JS/TS（`@pydantic/monty`）、Rust crate、WASM；社区有 Go / Dart 绑定，**没有官方 Java 绑定**。
- 安全模型：默认无文件系统、无环境变量、无网络、不能起进程；宿主只能通过显式传入的 host functions / `ClassInstance` / `MountDir` / `os` 回调访问；有内存（`max_memory`）、执行时长（`max_feed_duration_secs`、`max_turn_duration_secs`）、递归、挂起次数（`max_suspensions`）、sleep 上限；worker 子进程崩溃隔离（空环境、默认 1000 次 checkout 后回收）；支持解释器级快照（几 KB，暂停/分叉）；`install_dependencies()` 只对嵌入式 CPython worker 有效，Monty 沙箱 worker 拒绝安装依赖。
- 限制：**无第三方包**（没有 numpy / pandas / openpyxl / requests，无 `sys.path` / site-packages）；标准库是子集（`socket`/`subprocess`/`threading`/`ctypes` 按设计缺失；`enum`/`inspect`/`logging`/`uuid`/`urllib` 等未实现）；类只能继承 Python 类和 `object`（不能自定义异常类）；`re` 用 Rust `fancy-regex`；`asyncio` 只有极简子集。文档中版本为 `1.0.0b3`（beta）。
- 性能（官方文档 `pydantic.dev/docs/monty/reference/alternatives/`，2026-09 实测，M3 Max）：
  - OSS Monty：warm pool 新沙箱 **0.8 ms**（连续 checkout 0.04 ms），10 条 REPL 命令 0.4 ms，新建 pool 5 ms；
  - Docker：新容器 195 ms，已有容器 `docker exec` 跑 10 条命令 700 ms；
  - 容器/云沙箱服务（Daytona）新沙箱约 1500 ms；Pyodide 2700 ms；WASI/wasmtime 16 ms。
  - 推文「0.004ms」「延迟为零」是 warm pool 最理想值且忽略语言完整性差距；「Docker 凉了」是标题党。
- 远程/服务端形态：`AsyncMontyRemote`（Python）/ `MontyRemote`（JS）/ `PoolConfig::remote`（Rust）走 gRPC；文档提到的生产服务端 `monty-server` **不在 OSS 仓库**（仓库 `scripts/` 只有开发用 `grpc_relay.py`；仓库无 `monty-server` crate），托管版 Agent Sandboxes 在 Logfire Cloud（beta，按调用计费），自托管/BYOC 需联系 Pydantic。→ **Java 后端要自建 Monty 能力，实际路径是自写 Python/Rust sidecar（本地 `pydantic_monty` / `monty-pool`）+ 进程内通信，或基于 `grpc_relay.py` 做 PoC，不是加个 Maven 依赖。**

### 3.1 结论

| 用途 | 能否用 Monty | 原因 |
| --- | --- | --- |
| 替代外部 Agent（Claude Code / Codex / Pi）的 Docker 沙箱 | **不能** | 外部 Agent 需要完整 OS：shell、Node/CLI 进程、文件系统、网络访问模型 API、长驻 ACP stdio 会话；Monty 只是纯内存 Python 子集解释器，起不了进程、没文件系统、没网络 |
| 自建 Agent 的轻量代码执行 / Code Mode（模型写 Python 调宿主工具、纯计算/JSON 处理） | **可评估** | 快、语言级隔离好、快照省心；代价是 Java 无官方绑定需自建 sidecar/远端 worker，不能装第三方库，只适合纯计算与编排，不是完整数据分析 |
| 完整 CPython / 数据分析（pandas、openpyxl 等） | 不能 | 没有第三方包；需要容器、WASI/Pyodide 或远程沙箱服务 |

## 4. 方向 A：外部 Agent 沙箱后端可插拔

### 4.1 目标与非目标

- 目标：把 `SandboxLauncher` 里写死的 `DOCKER/LOCAL` 抽成可插拔的**沙箱后端**；现有 DOCKER/LOCAL 行为、配置、`/status`、管理端界面保持兼容，**DOCKER 作为轻量默认路径始终保留**；OpenSandbox 作为**可选远程后端**（公司有运维经验且提供 Java SDK），只在需要集群/强隔离/远程执行时启用。
- 非目标：不改 ACP 协议与 `AcpExternalClient` 的文本协议逻辑；不改外部 Agent 的权限档模型；不做多租户计费；不替换现有 Docker 默认值（开源部署仍可只用 Docker）。

### 4.2 现有耦合点（后端契约必须覆盖）

从 `ExternalAgentService.start()` / `deleteSession()` 抽出，沙箱后端要提供：

1. **会话文件/状态存取**：准备会话工作区与状态目录（现为宿主路径，挂载到 `/workspace`、`/root`）；上传附件到工作区；删除会话时清理。
2. **进程启动与流式 stdio**：按 `command`、`env`、`cwd` 启动长驻进程，暴露 stdin / stdout（供 `AcpExternalClient`）与 stderr（尾部日志）。
3. **生命周期**：`alive()`、`destroy()`（先 `session/cancel`，再杀进程/容器/沙箱）、超时清理（现为 1500ms 后强杀）。
4. **配置面**：每个运行底座的 `sandboxMode`、`sandboxImage`；全局连接配置、资源限额、网络策略；`status()` 上报当前可用模式；管理端只展示可用后端。
5. **安全**：镜像与命令白名单/校验；密钥只经受控注入且不进日志/审计/接口；网络出站策略；每工作区并发/配额（可后置）。

### 4.3 接口草案（放在 `plugento-external-agent` 内部，先不跨模块）

```java
public interface SandboxBackend {
    String id();                                  // LOCAL / DOCKER / OPENSANDBOX ...
    boolean available();                          // 配置齐全且连通
    SandboxSession open(SandboxSpec spec);        // spec: workspaceId, sessionId, image, env, network, limits
}

public interface SandboxSession {
    SandboxProcess start(ProcessSpec spec);       // command, cwd, env
    void writeFile(String relativePath, byte[] content); // 附件上传/工作区写入
    void close();                                 // 释放本次 Run 资源（容器/命令）
    void deleteSessionData();                     // 会话删除时清理工作区/状态
}

public interface SandboxProcess {
    InputStream stdout(); OutputStream stdin(); InputStream stderr();
    String cwd(); boolean alive(); void destroy();
}
```

- `SandboxLauncher` 变成后端注册表/分发器：`LocalSandboxBackend`、`DockerSandboxBackend` 原样搬迁现有逻辑（`docker run` 参数、`destroy` 里 `docker rm -f`）。
- `ExternalAgentService` 改为依赖 `SandboxBackend` 与会话抽象；`AcpExternalClient` 只改构造函数参数类型（仍是 InputStream/OutputStream）；超时/取消改为 `process.destroy()` + 后端清理钩子。
- 管理端：`status().sandboxModes` 按已配置后端动态返回；`validateSandbox` 按后端校验（例如远程后端不需要本地镜像时允许留空或要求镜像名）。
- 远程后端 `SandboxProcess` 的 stdin/stdout 可用 WebSocket 包装成流（见 §4.5 验证结果），`AcpExternalClient` 协议层不变。
- **已实现（A1，2026-12-24，工作树未提交）**：实际接口为 `SandboxBackend`（`id/available/open/deleteSessionData`）、`SandboxSession`（`writeFile/start`）、`SandboxProcess`（`stdout/stdin/stderr/cwd/alive/destroy`）与 `SandboxSpec(workspaceId, sessionId, runId, image)`；`LocalSandboxBackend`/`DockerSandboxBackend` 已搬迁原逻辑，`SandboxLauncher` 按 `sandbox_mode` 分发，`status().sandboxModes` 与模式校验由后端列表动态生成；删除会话统一走 `SandboxLauncher.deleteSessionData`；新增 `SandboxLauncherTest`（5 用例）。

### 4.4 候选后端对比

| 后端 | 形态 | 隔离 | 长驻 stdio / 交互 | 文件与状态 | 成熟度/接入 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| `LOCAL` | 宿主进程 | 无（仅测试） | 原生 Process | 宿主目录 | 已有 | 保留测试 |
| `DOCKER` | 本机 Docker | 容器 + 内核 cgroups | 原生 `docker run -i` stdio | 宿主 bind mount | 已有 | 保留默认 |
| **OpenSandbox**（`opensandbox-group/OpenSandbox`，AAIF，Apache-2.0） | 自托管控制面 + 沙箱数据面；Docker 单机 / K8s / Fast Sandbox（Firecracker microVM） | 容器 / Kata / PeerPods / Firecracker | `execd`：SSE 流式命令（无 stdin）、**PTY WebSocket `/pty`**、状态化 bash 会话、Jupyter 代码上下文；任意应用端口可经 `GET /sandboxes/{id}/endpoints/{port}` 访问 | 沙箱文件系统 + 文件 API 上传/下载/搜索/权限；卷；TTL/续期、pause/resume、快照 | 官方 **Java/Kotlin SDK**（Maven `com.alibaba.opensandbox:sandbox`）；上游最新 `release-1.3.1`（2026-12-14）；公司内部已用 `release-1.2.0`（Docker 单机，server/execd/egress 成套）及更早的 1.1.x 旧部署 | **可选后端（2026-12-24 调整）**：远程/集群/强隔离场景；DOCKER 仍是轻量默认，OpenSandbox 不作默认依赖（见 4.5） |
| E2B / Daytona / Modal 等云沙箱 | SaaS / 混合 | 微虚拟机/容器 | 以命令执行/文件 API 为主，需适配长驻流 | 文件 API、暂停恢复 | 需外网与凭据；Java 无官方一等 SDK（多 REST） | 可作后续适配器，不进首批 |
| K8s Job / 自建集群 | 自研 | Pod | 需自建流式与文件同步 | PVC/对象存储 | 运维与改造成本最高 | 不优先 |

**定位（2026-12-24 调整）**：当前 `SandboxLauncher` 是单机 Docker CLI 的轻量封装，对单机部署已经够用；OpenSandbox（Docker 单机）仍是容器 + cgroups，**隔离并不比现在的 Docker 沙箱更强**，多出来的是一层控制面与文件/生命周期/出站策略 API。它的收益在 K8s / 微虚拟机（Kata、Firecracker）、池化、应用机不装 Docker、需要远程或统一沙箱 API 的场景。因此 A 方向改为**轻量默认（DOCKER）+ OpenSandbox 可选后端**，测试用 OpenSandbox 实例部署到单独的 4C16G 服务器验证，不进入默认部署前提。

**公司内部 OpenSandbox 现状（2026-12-16 调研）**：开发环境与离线交付包部署 `release-1.2.0`（Docker 单机，server/execd/egress 成套，host 网络，仅用 5 个基础 REST 接口 + API Key 头）；某生产沙箱机（地址 `*.*.*.*`）仍是 `server:latest`（0.1.0.dev0）+ `execd:v1.1.0` + `egress:v1.1.7`；上游最新 `release-1.3.1`。Plugento 若接入，需要单独约定版本下限（建议 ≥1.2，PoC 用 1.3.x）。

### 4.5 OpenSandbox 适配重点与难点

1. **会话模型：每 Plugento 会话一个持久沙箱（推荐）还是每 Run 一个临时沙箱？**
   - 现有 Docker 模型：每 Run 起容器、宿主目录挂载保留状态/工作区。远程沙箱无法直接挂载应用宿主目录，所以改为「每会话一个 OpenSandbox 沙箱」更自然：`/workspace` 与 `/root`（底座 HOME）都在沙箱文件系统里，跨 Run 持久，ACP `session/load` 照旧；TTL + renew-on-access / idle auto-pause 控制成本；会话删除/重置时销毁沙箱。
   - 风险：应用重启/崩溃会留下孤儿沙箱 → 用沙箱 metadata 打 `workspaceId/sessionId` 标签 + TTL 兜底 + 启动时按标签对账清理；沙箱被 TTL 回收后重新创建（状态丢失时退回新会话 prompt）。
2. **ACP 的 stdio 怎么过远程边界（2026-12-24 已在测试实例验证）**：
   - `execd` 的 `POST /command` 是 SSE 输出日志，**没有 stdin**，不能直接承载 ACP JSON-RPC 双向流。
   - Docker `bridge` 模式下，`get_endpoint(port)` 返回的是 `{eip}:{execd 宿主映射端口}/proxy/{port}` —— `execd` 内置 HTTP/SSE/**WebSocket** 反向代理，**不是裸 TCP**；`socat`/TCP 端口桥不适用（除非切到 `[docker] network_mode = "host"`，未验证且端口易冲突）。
   - **验证通过（方案 1）**：沙箱内跑 WebSocket 桥（监听 `127.0.0.1:<port>`，每条 WS 文本帧 = 一行 JSON-RPC，转发到底座进程 stdin/stdout；stderr 单独落文件）；应用侧连接 `ws://{eip}:{execd映射端口}/proxy/{port}`，用 JDK 11+ `java.net.http.WebSocket` 包成 InputStream/OutputStream 喂 `AcpExternalClient`。实测：`initialize` ~43ms、`session/new` ~44ms、`session/prompt` ~142ms（假底座内部 sleep 100ms），>125 字节多字节帧正常，并发两个连接各自拉起独立底座进程，关闭连接即回收进程。
   - 外部客户端访问前需在 `[server]` 配 `eip`（公网 IP/域名），否则 endpoint 返回宿主内网 IP（如 `192.168.x.x`）；应用端口 endpoint 的 `headers` 为空（无额外鉴权头，靠映射端口 + 外网访问控制；正式上线应配合安全组/防火墙限制端口段）。
   - 方案 2（备选，未测）：`execd` 的 PTY WebSocket `/pty` 会话直接跑底座命令；需确认 raw 模式、回显/CR-LF 处理、stderr 合并。
3. **附件与产出**：附件用文件 API 上传到 `/workspace`；外部 Agent 目前不回写产物到工作台（ADR-0010/0012 现状），首版不需要产物回收；`deleteSession` 调销毁沙箱即可。
4. **密钥与网络**：模型 API Key 目前是 `-e KEY` 注入容器环境。OpenSandbox 可选 **Credential Vault**（出站 TLS 注入凭据，沙箱内看不到明文）或至少进程 env 注入 + 出站 `networkPolicy` 只放行模型网关域名、拒绝内网/元数据地址（169.254.169.254）。这是相对现有 Docker 的安全收益。
5. **取消/超时**：沿用 `abortTurn()` 发 ACP `session/cancel`，随后关闭桥接流、杀沙箱内进程（execd 中断/删命令）或停沙箱；`Launched.destroy()` 语义映射为 `close stream + stop process`。
6. **配置与界面**：
   - `Plugento` 全局配置（环境变量名待定，按 AGENTS.md 同步 `application.yml`、`security-and-config.md`、`.env.example`）：如 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL`、`..._API_KEY`、`..._RUNTIME`（docker/kubernetes）、默认镜像/模板、超时、是否启用；`ExternalAgentProperties` 扩展。
   - `agent_runtimes.sandbox_mode` 增加 `OPENSANDBOX`；`/status.sandboxModes` 按后端可用性返回；管理端「运行底座」沙箱选项跟随后端列表；启用时不再要求本地 `sandboxImage` 或改为填 OpenSandbox 镜像/模板。
   - 默认后端仍是 `DOCKER`（现有部署零变化）。
7. **依赖选择**：官方 Java SDK（`com.alibaba.opensandbox:sandbox`）功能最全（生命周期、命令 SSE、文件、PTY/端口、快照），但会引入新依赖与版本约束；备选是照内部经验手写最小 REST + SSE/WebSocket 客户端（代码更多但可控、易离线构建）。PoC 阶段先验证 SDK 版本、许可证（Apache-2.0）与 Java 版本兼容。

### 4.6 方向 A 分期

- **A1（S，纯重构，2026-12-24 已完成）**：`SandboxBackend` / `SandboxSession` / `SandboxProcess` 接口 + LOCAL/DOCKER 搬迁；`ExternalAgentService` 改依赖接口；管理端行为不变。
- **A2（M–L，可选后端 PoC，测试机验证）**：`OpenSandboxBackend`：建/删沙箱、TTL 与 metadata 对账、文件上传、**WebSocket 端口桥**（已单独验证，见 §4.5/§4.8；真实 `pi-acp` 底座已跑通，见 §4.8）跑通真实 `claude-code` 底座 ACP 一轮对话、取消/超时、断线清理；默认路径仍是 DOCKER。
- **A3（M，完善）**：管理端选择后端、配额/并发上限、Credential Vault/egress 策略、模板/预热池、可观测（Trace/日志带沙箱 id）、多后端文档与部署说明。

### 4.7 A 的未决问题

- 每会话持久沙箱 vs 每 Run 临时沙箱（状态与孤儿沙箱的权衡）。
- 端口桥已定为 WebSocket 桥（over execd `/proxy/{port}`，见 §4.5/§4.8）；待定：桥进程是打进 `plugento-agent-runtime` 镜像（Node/Python 小桥，无需 socat）还是复用 execd PTY；是否接受镜像里多一个桥脚本依赖。
- 使用官方 Java SDK 还是手写最小客户端。
- 首版是否要 Credential Vault / egress 策略，还是先只做 env 注入 + `networkPolicy` 白名单。
- OpenSandbox 版本下限与镜像来源（是否复用 `plugento-agent-runtime` 镜像，需推送到目标环境可拉取的镜像仓库）。

### 4.8 OpenSandbox 测试实例（2026-12-24）

- 位置：一台自有 4C16G 测试服务器（地址、API Key 不入库；仅用于可选后端验证，不属于默认部署前提）。
- 部署：`opensandbox-server 1.3.1`（Python venv + systemd 服务 `opensandbox-server`，自启）+ Docker runtime + SQLite + API Key 鉴权；服务端口 `18088`（公网可达，未带 Key 返回 401）；配置 `/opt/opensandbox/sandbox.toml`（600）。
- 镜像：`execd:release-1.3.1`（209MB）、`egress:release-1.3.1`（557MB）、`code-interpreter:v1.1.0`（10.5GB）。
- 已实测：`/health`、`/version` 正常；`CodeInterpreter` 建箱（1 核 / 1Gi，约 2s 创建）、执行 Python 输出正常、同一沙箱内两次调用变量保持（`x = 4` → `x * 10 = 40`）、`destroy()` 后无残留容器。
- 端口桥实测（2026-12-24）：Docker `bridge` 模式下配置 `[server] eip` 公网 IP 后拿到 `{eip}:{映射端口}/proxy/{port}`（execd 反向代理，支持 HTTP/SSE/WebSocket，不支持裸 TCP）；沙箱内 Node WebSocket 桥 + 假 ACP 底座，从本机经公网 `ws://.../proxy/18765` 跑通 `initialize` / `session/new` / `session/prompt`（含 >125 字节中文帧、并发两个连接各自独立底座进程、stderr 不混入流、断连回收进程），测后沙箱销毁无残留。
- 真实底座实测（2026-12-24）：用仓库 `docker/agent-runtime` 构建 `plugento-agent-runtime:latest`（Node 22 + pi-acp 0.0.36 / claude-code-acp / codex-acp / openclaude），在 OpenSandbox 沙箱内以 `plugento-pi-acp.sh` 启动 Pi 底座，`OPENAI_BASE_URL` 指向沙箱内 mock OpenAI 兼容服务（`stream=true` 的 `/v1/chat/completions`）；经公网 WebSocket 端口桥完成 `initialize`（~321ms，返回 `agentInfo: pi-acp 0.0.36`）、`session/new`（返回 sessionId，默认模型 `custom/mock-model`）、`session/prompt`（~152ms，流式 `agent_message_chunk` 文本 `hello from pi in sandbox`，`stopReason=end_turn`）；agent stderr 为空，测后销毁无残留。未测真实模型网关与 `claude-code` / `codex` 底座。
- 待实测：execd `/pty` raw 模式、`commands` SSE 取消/超时、Java SDK（Maven `com.alibaba.opensandbox:sandbox`）、`claude-code` / `codex` 底座与真实模型网关、Credential Vault、与 1.2.0 的兼容性、`host` 网络模式裸 TCP 方案（未测）、每会话持久沙箱的跨 Run 复用与 TTL 对账。

## 5. 方向 B：自建 Agent 代码执行沙箱 / Code Mode

### 5.1 目标与边界

- 目标：给 **NATIVE Agent** 提供受控的代码执行工具（如 `python_run`），作为**可选模块**（默认关闭，工作区级功能开关 + 平台级配置）；执行走确认卡、Trace、产物、配额；运行时后端可插拔。
- 不含外部 Agent（它们自带工具与执行循环，不走内核 `ToolGateway`）；首版不做 Code Mode 的宿主工具回调（见 5.6），先把「模型写一段 Python、拿到 stdout/结果」做稳。

### 5.2 接入点（沿用现有模式）

- 新 Maven 模块 `plugento-code-sandbox`（可选）：
  - `CodeSandboxConfiguration`：`PlatformModule` 描述符（id `code-sandbox`、capabilities `["code-sandbox"]`、`featureKey` `features.code-sandbox`；是否加管理端菜单待定）；`ToolProvider` Bean。
  - `PlatformSettingsService` 增加 `features.code-sandbox` 布尔项（参照 `features.knowledge`，默认 `false`）。
  - `BuiltinExtensionsConfiguration.registerBuiltinExtensions()` 会自发现所有 `ModuleToolProvider` Bean 并注册，无需改内核。
- `CodeSandboxToolProvider implements ModuleToolProvider`：
  - `extensionId = "code-sandbox"`、`trustLevel = TrustLevel.BUILTIN`、`available(workspaceId) = settingsApi.isFeatureEnabled(ws, "code-sandbox")`；
  - `requiresPluginGrant()`：`KnowledgeToolProvider` 用 `false`（模块工具不在插件授权列表里）；代码执行首版建议也 `false`，改由「工作区功能开关 + 非只读工具默认人工确认」控制；若要求按 Agent 授权，需要核对 Agent 向导的 `pluginKeys` 来源能否选择模块 id（待确认）。
  - 工具 `python_run`：描述明确「在隔离沙箱执行 Python 代码，返回 stdout/stderr/异常，超时/输出会被截断」；`ToolDescriptor(name, desc, schema, readOnly=false, destructive=false, origin="code-sandbox")`。
- 治理自动生效：默认策略下 `readOnly=false` 的 builtin 工具**每次调用都要人工确认**（`TrustAwarePolicyProvider`）；`ToolGatewayImpl` 自动写 `TOOL_CALL` Trace、推 `tool.started/finished`、收集 `ArtifactRef`；`ToolInvocationContext` 提供 `workspaceId/sessionId/runId/userId/agentProfileId`，可按会话维度复用执行环境。
- 配额/限额：工具入参 `timeoutSeconds`（默认 10s，上限 60s）、`maxOutputBytes`（默认 20KB 截断并在结果里注明）；平台级每工作区并发上限与每分钟调用上限（后置可加）。

### 5.3 候选运行时对比

| 运行时 | 语言/库 | 隔离 | 速度 | 文件/产物 | Java 接入 | 结论 |
| --- | --- | --- | --- | --- | --- | --- |
| **Monty** | Python 子集、**无第三方包**、标准库子集 | 语言级（无 fs/env/net，除非显式 host functions/mounts）；worker 子进程 | 池化后亚毫秒~毫秒级（官方 0.8ms 新沙箱 / 0.4ms 10 条 REPL） | 只能通过 `MountDir`/host functions 访问；快照几 KB | **无官方 Java 绑定**；OSS 无生产 `monty-server`（只有 `scripts/grpc_relay.py`），需自写 Python/Rust sidecar | 适合「纯计算 / Code Mode / 轻量快速路径」，不是完整代码解释器；PoC 候选 |
| **OpenSandbox Code Interpreter** | 完整 CPython（及 Java/Go/TS 上下文），可带镜像内依赖 | 容器/微虚拟机 | 建箱百毫秒~秒级（可池化） | 持久 Jupyter kernel（`/code/context`、`/code` SSE）、文件 API、卷 | 官方 Java SDK；与方向 A 共用一套 OpenSandbox 服务/配置 | **可选后端（2026-12-24 调整）**：远程/集群/更强隔离；需要外部 OpenSandbox 服务 |
| Docker 本地（python 镜像） | 完整 CPython + 镜像内库 | 容器 | 每调用 `docker exec` 级（百毫秒起） | 可挂载会话目录/下载产物 | 复用现有 Docker 经验；外部 Agent 模块已要求 Docker | **已定（2026-12-24）：B 首版轻量默认后端**；保证无 OpenSandbox 也能跑，容器生命周期自己管 |
| WASI/wasmtime（CPython WASI） | 接近完整 CPython，纯 Python 包可挂载 | WASM/WASI capability | 16ms 起（预编译模块），需自管 module/stdlib | 预打开目录 | Java 需 wasmtime JNI 或 sidecar | 备选，接入成本大于收益 |

**Code Interpreter 细节（OpenSandbox）**：`execd` 数据面提供 `POST /code/context` 创建持久 Jupyter kernel、`POST /code` 以 SSE 流返回 `stdout/result/execution_count/error`；官方 `opensandbox/code-interpreter` 镜像支持 Python/Java/Go/TS；生命周期用沙箱 TTL/pause/snapshot；配合文件 API 上传附件、下载生成文件作为 `ArtifactRef`。

### 5.4 设计要点

1. **执行环境按什么粒度存在**（「按 Run 隔离」的含义）：
   - 术语：Plugento 里一个会话（session）包含多轮用户消息，每条用户消息触发一次 **Run**（`runs` 一行，由 `DefaultHarnessEngine` 跑模型 ↔ 工具循环直到给出最终回答）；同一次 Run 内模型可能多次调用 `python_run`（例如先读数据、再计算、再画图）。团队协作会话里，不同成员触发的 Run 也各自独立。
   - **按调用隔离**：每次 `python_run` 都起一个全新环境（Monty checkout / 新沙箱），变量不保留；最安全但多步分析要把所有步骤塞进一段代码，体验差。
   - **按 Run 隔离（已确认 2026-12-24）**：一次 Run 的第一次 `python_run` 懒创建执行环境（轻量默认：本地 Docker Python 容器；可选：OpenSandbox 沙箱 + Jupyter kernel context），**同一次 Run 内后续 `python_run` 复用同一环境**（变量、import、已加载的数据、工作目录都在）；Run 结束（完成/失败/取消/超时）即销毁，下一条用户消息（新 Run）从干净环境开始。例：用户问「帮我分析这个 Excel 并画图」，模型先 `python_run` 读表、再 `python_run` 计算、再 `python_run` 画图 —— 三次调用共享同一 kernel/容器；用户下一句「再换个口径」是新 Run，旧变量不再存在，需要从产物文件/对话上下文重新开始。隔离键可用 `(workspaceId, sessionId, runId)`，运行中放 JVM 内存（单实例前提）或给容器/沙箱打 `plugento-run-id` 标签，终态/超时/TTL 清理并做孤儿对账；生成文件在销毁前下载登记为 `ArtifactRef`，否则随执行环境销毁。
   - **按会话持久**：执行环境跨 Run 存活到会话删除（类似 notebook 一直开着）；方便「接着刚才的算」，但要 LRU/TTL 回收长期资源，且共享会话里其他成员/后续 Run 可能看到上一位成员留下的变量与文件，与 R3-1 委托身份和共享会话边界冲突，v1 不采用。
   - 已确认（2026-12-24）：v1 按 **Run** 隔离；隔离粒度可留配置项（按调用/按 Run/按会话）但默认按 Run。
2. **文件与产物**：
   - 附件/工作区文件入口：v1 仅支持代码内联数据或由模型把文件内容作为参数传入（大小上限）；需要文件时再接平台文件存储（`FileApi` / `FileStorage`），由沙箱后端上传/下载。
   - 产物：OpenSandbox/Docker 下把生成文件下载为 `ArtifactRef`，交给 `ArtifactCollector` 出现在工作台「产出文件」；Monty 无文件系统，首版无产物。
3. **确认与审计**：默认每次调用弹确认卡（policy 可配）；工具入参/结果写 Trace（已有脱敏/截断风格）；代码内容可能很长，Trace 里截断策略与现有 `Texts.truncate` 一致；不把代码里的密钥/环境变量回显（沙箱不注入平台密钥，代码执行不需要 LLM Key）。
4. **安全**：
   - 默认不注入任何平台凭据、不挂载宿主目录；网络默认关闭或仅白名单（能否 `pip install` 由管理员配置决定，默认禁止）。
   - 资源限制：时间/内存/输出大小/并发；沙箱镜像固定并锁定版本；错误信息不回传宿主路径。
   - Monty sidecar 进程本身以宿主权限运行，需单独系统用户/容器化并限制目录；本地 worker 必须限制 `max_suspensions`/`max_memory`/超时（官方建议）。
5. **管理面**：平台设置里加「代码执行」模块开关；运行时选择（默认 `docker`；可选 `opensandbox` / `monty`）与对应连接配置（Docker 镜像、OpenSandbox URL/Key/镜像、Monty sidecar 地址）；前端「运行底座/代码执行」管理页（v1 可只读展示状态与开关，配置走环境变量）。
6. **可观测**：复用 `TOOL_CALL` Trace（可加属性 backend、image、durationMs、exitCode）；`tool.started/finished` 事件前端已有；沙箱 id 写 Trace attributes 便于排障。

### 5.5 方向 B 分期

- **B1（M，2026-12-24 已完成）**：`plugento-code-sandbox` 模块骨架 + `PlatformModule`（`code-sandbox`）+ 设置项 `features.code-sandbox` + `python_run` 工具 + **本地 Docker Python 执行后端**（按 Run 起一个 `docker run --rm -i` 容器并常驻 Python 执行循环，同 Run 多次调用共享变量；`--network none`、无宿主挂载、`--cap-drop ALL`、`no-new-privileges`、1 CPU/512m/128 pids、tmpfs `/tmp` 与 `/workspace` 各 64m；超时默认 10s/最大 60s 后销毁容器；stdout/stderr 各自截断默认 20000 字符；后台回收线程按 Run 状态与 30 分钟寿命清理容器）；单元测试 + `SettingsIntegrationTest` 显隐断言。
- **真实 Docker 冒烟（2026-12-24）**：在自有 4C16G 服务器上用 JDK 25 直接运行编译后的 `DockerCodeSandboxRuntime`（服务器本机 Docker，镜像 `docker.m.daocloud.io/library/python:3.12-slim`）：同 Run 变量保留（`x=4` → `x*10=40`）、除零异常、输出截断（100 字符）、`--network none` 断网（URLError）、2s 超时销毁后重建、Run 标记 `COMPLETED` 后回收线程清理容器（再次执行 `x in globals()` 为 `False`）、`close()` 后无残留容器。顺带修复：内嵌 Python 脚本改用单引号字面量（兼容 Windows ProcessBuilder 参数转义）、容器销毁同步等待 `docker rm -f` 完成（避免同名容器竞态）。
- **B2（M）**：文件与产物（附件上传、生成文件下载为 `ArtifactRef`）、TTL/回收/并发配额、管理端状态与开关；**可选** OpenSandbox Code Interpreter 后端（远程/集群/更强隔离场景，复用 OpenSandbox 服务与 Java SDK）。
- **B3（M–L）**：Code Mode 宿主函数（模型写的 Python 调已注册工具）、多语言上下文、每工作区配额与审计增强；可选的 Monty sidecar 轻量后端（纯计算 fast path）。

### 5.6 Code Mode 课题（B3）

- 思路：模型输出一段 Python，在其中直接调用 `knowledge_search(...)`、某插件工具等宿主函数；宿主函数在 Plugento 进程执行（Monty `external_lookup` / OpenSandbox 不直接支持同类回调，需自建 RPC）。
- 关键问题：
  - 宿主函数调用必须回到 `ToolGateway` 才能复用确认、Trace、授权与审计；嵌套调用会阻塞外层工具线程等待确认（可行但要把事件/步骤编号与取消语义理清）。
  - Monty 的 host functions 运行在嵌入侧（Python/Rust/JS），Java 需自建回调通道；OpenSandbox 的 Jupyter kernel 里调用宿主需反向 HTTP/WebSocket RPC，并做鉴权。
  - 收益（减少工具往返、减少 schema token）与 R3-4「工具与文档渐进披露」相呼应，但复杂度明显高于普通代码执行 → 放 B3/rc.4，先在 B1/B2 验证基础执行。

## 6. A 与 B 的关系：是否共用沙箱基础层

- **共同点**：都需要「创建/销毁沙箱、分配资源、上传/下载文件、超时回收、出站网络策略、镜像管理」，若都选 OpenSandbox，可共用一套服务、连接配置、镜像仓库与配额；若都选 Docker，也可共用 docker 命令封装。
- **不同点**：A 要长驻进程 + 双向 stdio（ACP）；B 要一次执行/持久 kernel + 文件产物。A 的沙箱按会话持久，B 的按 Run 短暂。
- 两种落地方式：
  1. **各自适配（先做这个）**：A 的接口留在 `plugento-external-agent` 内；B 独立模块。代码上各有一个 OpenSandbox 客户端，共享全局连接配置与环境变量命名；重复少量胶水，但不动模块边界、可独立上线。
  2. **共用 `plugento-sandbox` 基础模块（若两边都做大）**：新增基础模块，`.api.` 包放 `SandboxRuntimeApi`（create/destroy/exec/attach/file/lifecycle 能力矩阵），`DockerSandboxRuntime`、`OpenSandboxRuntime` 实现只写一次；`plugento-external-agent` 与 `plugento-code-sandbox` 只 import `.api.`（符合 ModularityTest）；装配在 `plugento-app`。代价是提前抽象、需要处理可选模块依赖（`requires`）与配置归属。
- 建议：**先按方式 1 做 A1+B1；当 A2（可选 OpenSandbox 后端）与 B1（Docker 轻量后端）都跑通后，再决定是否抽第 2 种共用层**（避免在没有第二个调用方前过度设计）。默认路径 A/B 都走 Docker（各自轻量实现）；若 A 与 B 都启用可选的 OpenSandbox 后端，两者直接共用同一套服务/连接配置/镜像清单/网络策略/配额口径，届时只需收拢客户端与配置，不必重写适配。

## 7. 建议的讨论稿默认方案

- **A**：做 A1 接口抽取（低风险纯重构）；**DOCKER 保持轻量默认**；OpenSandbox 作为可选远程后端做 A2 PoC（部署到单独的 4C16G 测试服务器，验证「每会话持久沙箱 + 端口桥跑 ACP + 文件 API + TTL 对账」）；OpenSandbox 不进入默认部署前提。
- **B**：新建 `plugento-code-sandbox` 可选模块，`python_run` 工具，BUILTIN 非只读 → 默认每次确认。**首版运行时（2026-12-24 调整）：本地 Docker Python 执行后端（轻量默认）**（完整 CPython + 镜像内库、按 Run 隔离、Run 结束销毁，保证无 OpenSandbox 也能跑）；**OpenSandbox Code Interpreter 作为可选后端**（需要 OpenSandbox 环境的部署或需要 Jupyter kernel/产物时启用）；Monty sidecar 留作后续「纯计算 / Code Mode」的可选后端；运行时接口按能力矩阵留扩展位。
- **与 rc.3 主线关系**：主线仍是 R3-1 + R3-4；A/B 作为追加候选，若排进 rc.3，最小可交付是 **A1 + B1**（接口与模块骨架，可控），A2/B2 视时间与联调环境放 rc.4。

## 8. 待拍板问题

| # | 问题 | 建议默认 |
| --- | --- | --- |
| 1 | 方向 A 的远程后端怎么定？ | **已拍板（2026-12-24）：轻量默认保留 DOCKER；OpenSandbox 作为可选远程后端**（A1 先抽接口，A2 在测试机部署 OpenSandbox 做 PoC） |
| 2 | 方向 A 每会话持久沙箱 vs 每 Run 临时沙箱？ | 每会话持久沙箱 + TTL/metadata 对账；PoC 中验证孤儿清理 |
| 3 | A 的 ACP stdin/stdout 走端口桥还是 PTY WebSocket？ | **已验证（2026-12-24）：端口桥可行，但必须是 WebSocket over execd `/proxy/{port}`（不是裸 TCP）；PTY 未测作备选** |
| 4 | A 接入用官方 Java SDK 还是手写最小客户端？ | PoC 先试官方 SDK，若依赖/版本不合适当场换手写 |
| 5 | 方向 B 首个运行时选 OpenSandbox Code Interpreter、Docker 还是 Monty？ | **已拍板（2026-12-24 调整）：轻量默认 + OpenSandbox 可选**——首版用本地 Docker Python 执行后端；OpenSandbox Code Interpreter 为可选后端；Monty 留后续 |
| 6 | B 的执行环境粒度：按 Run 还是按会话持久？ | **已确认（2026-12-24）：按 Run 隔离**；后续如需「接着上次的变量」再评估按会话持久 |
| 7 | B 工具是否每次调用都确认？ | 是（默认策略自动满足），管理员可换策略；`requiresPluginGrant` 沿用 knowledge 的 false + 模块功能开关 |
| 8 | A 与 B 是否共用 `plugento-sandbox` 基础模块？ | 先不抽，各自适配 + 统一配置规范；A2/B2 都落地后再评估 |
| 9 | rc.3 窗口内 A/B 各做到哪一步？ | **已实现（2026-12-24，工作树）：A1（接口抽取）+ B1（模块+Docker Python 后端）**；A2/B2 视时间放 rc.4 或并行 |

## 9. 未验证点

- **OpenSandbox**：已部署 1.3.1 测试实例（Docker runtime）并验证 `/health`、鉴权、建箱、Python code 执行与变量保持、销毁，ACP WebSocket 端口桥与真实 `pi-acp` 底座（mock 模型）一轮对话（见 §4.8）；以下仍待实测——execd `/pty` 是否支持 raw 模式、`commands` SSE 取消/超时行为、Java SDK 的当前 Maven 版本与 API 稳定性、1.2.0 与 1.3.1 的兼容性（内部现有部署在 1.2.0）、`claude-code` / `codex` 底座与真实模型网关、Credential Vault 在 Docker 单机是否可用、每会话持久沙箱的跨 Run 复用与 TTL 对账。
- **Monty**：未实测；Java ↔ Monty sidecar（Python `pydantic_monty` 本地 pool 或 Rust `monty-pool`）链路未做 PoC；`monty-server` 非 OSS，`scripts/grpc_relay.py` 仅开发用途；Python 子集能否覆盖真实企业用例未评估。
- **现有代码**：`ModuleToolProvider.requiresPluginGrant()` 与 Agent 向导插件授权列表的关系只查了 `ToolRegistry`/`AgentProfileService.pluginAllowed`，没有核对前端插件选项来源；`features.*` 设置项在管理端的展示/权限细节未核对。
- **性能与容量**：现有 Docker 沙箱（单机 docker、每 Run 一容器、1C/512M）的并发瓶颈未压测；Docker 本地代码执行后端（按 Run 启停容器 + `docker exec`）的延迟/并发未压测；OpenSandbox 池化（K8s Pool / Fast Sandbox）未评估；Monty 收益在 LLM 延迟（秒级）占比下的体感未验证。
- **部署**：OpenSandbox 已定为可选后端、不作为开源默认部署依赖；版本下限、离线交付形态均未定；网络策略（出站白名单、模型网关可达性）细节未验证。

## 10. 参考

- Monty：<https://github.com/pydantic/monty>；文档 <https://pydantic.dev/docs/monty/>；安全模型 <https://pydantic.dev/docs/monty/concepts/security/>；限制 <https://pydantic.dev/docs/monty/limitations/>；运行时限制 <https://pydantic.dev/docs/monty/concepts/resource-limits/>；对比 <https://pydantic.dev/docs/monty/reference/alternatives/>；远端客户端 <https://pydantic.dev/docs/monty/api/python/remote/>
- OpenSandbox：<https://github.com/opensandbox-group/OpenSandbox>；架构 <https://github.com/opensandbox-group/OpenSandbox/blob/main/docs/architecture/index.md>；API <https://github.com/opensandbox-group/OpenSandbox/blob/main/docs/api/index.md>；Claude Code 示例 <https://github.com/opensandbox-group/OpenSandbox/blob/main/docs/examples/claude-code.md>；Code Interpreter 示例 <https://github.com/opensandbox-group/OpenSandbox/blob/main/docs/examples/code-interpreter.md>
- 仓库：`backend/plugento-external-agent/.../sandbox/SandboxLauncher.java`、`.../application/ExternalAgentService.java`、`.../acp/AcpExternalClient.java`、`backend/plugento-kernel/.../tool/ToolGatewayImpl.java`、`backend/plugento-knowledge/.../tools/KnowledgeToolProvider.java`
