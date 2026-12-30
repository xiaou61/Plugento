# rc.5 外部环境联调验收清单（OIDC / 企微 / 钉钉飞书 / ACP / OpenSandbox）

> 状态：Active · 版本：`0.0.1-rc.5` · 更新：2026-12-30
>
> 关联：[security-and-config.md](security-and-config.md) §5、[testing-and-delivery.md](testing-and-delivery.md) §1、[upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md)、[release-checklist-0.0.1.md](release-checklist-0.0.1.md)
>
> **脱敏红线**：本文所有地址、域名、CorpID、AgentID、AppID、Token、Secret、API Key、证书路径一律使用占位符；真实验收值只存在服务器本机 `EnvironmentFile`（600）、管理端加密配置或执行环境变量中，不得写入仓库、截图、Issue/PR 或验收记录文件。
>
> **如实标注口径**：本文件区分「本地模拟已覆盖（自动化测试）」「真环境待验收」「已知限制」。**未在真环境执行的项不得写成通过**；执行后按 §7 记录模板填写脱敏结果。

## 1. 验收总则

| 项 | 要求 |
| --- | --- |
| 环境 | 隔离/预发实例（单后端实例，ADR-0072），使用测试工作区与测试账号；不应对生产数据做破坏性验证 |
| 版本 | 目标版本 `0.0.1-rc.5`（或待发布的 `0.0.1` 正式版）部署包；健康检查 `/actuator/health`、`/actuator/health/readiness` 为 UP |
| 凭据 | 真实凭据由业务方/管理员在目标环境提供并只存服务器本机或加密配置；仓库侧只保留环境变量名与占位符 |
| 记录 | 每项记录：执行时间、环境类型、目标、步骤、结果（通过/失败/阻塞）、证据摘要（脱敏日志/截图局部）、问题 Issue；不得包含真实地址/账号/密钥/回调 URL 中的真实 token |
| 判定 | 所有「通过标准」逐项满足才算通过；受外部依赖阻塞时记为「待验」并写入发布说明已知限制 |

## 2. OIDC 企业登录（SSO）

### 2.1 当前覆盖状态

| 覆盖类型 | 内容 | 位置 |
| --- | --- | --- |
| 本地模拟已覆盖 | OIDC Discovery、Authorization Code + PKCE S256、state 一次性、token 换码、RS256 `id_token`/JWKS 验签、userinfo 兜底、自动开通 `MEMBER`、二次登录复用、停用拒绝与审计 | `SsoIntegrationTest`（本地假 IdP） |
| 本地联调工具 | Go 实现的 Mock OIDC（discovery/authorize/token/userinfo/jwks/healthz，临时 RSA 密钥） | `tools/mock-oidc`（`README.md`、`go test ./...`） |
| **真环境待验收** | 真实企业 IdP（Keycloak / Azure AD / Okta / 企业自建 OIDC）兼容性、回调域名 HTTPS、企业邮箱域名白名单、账号映射与自动开通策略、退出/登出行为、真实浏览器完成全流程 | 执行下方 §2.2 |

### 2.2 验收步骤

1. **前置**：在目标环境登录管理端（`/admin/`）→「组织管理 → 企业接入」→ 新增身份提供方，类型选 **OIDC**；准备测试用企业账号（与 `allowedDomains` 匹配）。
2. **配置**（管理端表单字段，真实值由环境提供，不写入仓库）：
    - `issuer`：真实 IdP issuer URL（占位 `https://<idp-host>/<realm>`）
    - `clientId`：`<oidc-client-id>`
   - `scopes`：建议 `openid profile email`
    - `allowedDomains`：`<company.example>`（占位）
    - `clientSecret`：`<oidc-client-secret>`（经 `SecretBox` 加密保存，只写不回显）
   - `autoProvision`：勾选（首次登录自动开通 `MEMBER`）；`enabled`：开启
    - 在 IdP 侧登记回调地址：`<Plugento 入口>/api/v1/auth/sso/<providerKey>/callback`
3. **登录流程**：打开工作台登录页 → 点击「企业 SSO」按钮 → 跳转 IdP 完成登录并授权 → 回到 Plugento 工作台；观察浏览器只获得 HttpOnly `plugento_session` Cookie（无前端 Token）。
4. **权限与审计**：首登后管理端「成员管理」出现该成员（`MEMBER`）；「操作日志」出现 `auth.sso.login`；再次登录复用同一账号不重复创建；停用提供方后登录入口消失/回调被拒绝并记审计；停用该成员后登录被拒。
5. **异常场景**：错误域名邮箱（不在 `allowedDomains`）被拒并记 `auth.sso.login.failed`；重复使用旧 state/回调被拒；`clientSecret` 错误时登录失败不泄露密钥；本地 `admin` 密码登录仍可兜底。
6. **可选联调**：本地/隔离环境可先用 `tools/mock-oidc` 复现（环境变量 `MOCK_OIDC_ISSUER`、`MOCK_OIDC_CLIENT_ID`、`MOCK_OIDC_CLIENT_SECRET`、`MOCK_OIDC_REDIRECT_URIS`、`MOCK_OIDC_USER_*` 等，均为占位值）；Mock 通过不等于真实 IdP 兼容。

### 2.3 通过标准

- [ ] 真实 IdP 浏览器登录全流程成功，无 500/循环跳转；回调后 `/api/v1/auth/me` 返回正确用户与角色 `MEMBER`（或已有成员原角色）。
- [ ] `id_token` 验签（若 IdP 返回）通过；issuer/audience/exp 校验生效；userinfo subject 与 `id_token` 一致。
- [ ] 邮箱域名白名单、自动开通、停用、审计 `auth.sso.login` / `auth.sso.login.failed`、`hasSecret=true` 且不回显 secret 全部符合预期。
- [ ] 验收记录填写到 §7 表（目标类型、结果、脱敏证据、问题）。

## 3. 企业微信（网页授权登录 + 双向渠道）

### 3.1 当前覆盖状态

| 覆盖类型 | 内容 | 位置 |
| --- | --- | --- |
| 本地模拟已覆盖 | 网页授权登录跳转/回调/成员自动开通/停用拒绝；企业微信双向渠道：回调 SHA1 验签 + AES-256-CBC 解密 + receiveid 校验 + MsgId 去重、消息触发 Run、互动卡片按钮确认、文本确认、越权拒绝、超时自动拒绝（测试配置 540s）、停用 404 与审计；凭据 `SecretBox` 加密只写不回显 | `SsoIntegrationTest`、`WeComChannelIntegrationTest`、`WeComCrypto` 相关单测（mock HTTP/本地加解密） |
| **真环境待验收** | 真实企业微信 CorpID/AgentID 应用、可信域名/回调 URL 配置、网页授权、消息回调与企业微信服务器互通、互动卡片与文本确认真实回执、企业微信 API 限流/错误码、超时与过期扫描、同机多应用 | 执行下方 §3.2 |

### 3.2 验收步骤

1. **前置开关**：部署环境设置 `PLUGENTO_WECOM_CHANNEL_ENABLED=true` 或在管理端「系统设置」开启 `features.wecom-channel`（默认关闭）；确认 `PLUGENTO_WECOM_CHANNEL_EXPIRY_SCAN_SECONDS`（默认 15）与 `PLUGENTO_WECOM_CHANNEL_CONFIRM_TIMEOUT_SECONDS`（默认 540，可由 `wecom.confirmTimeoutSeconds` 覆盖）符合验收窗口。
2. **身份提供方（网页授权登录）**：管理端「企业接入」新增类型 **企业微信** 的身份提供方：`corpId`、`agentId`、`apiBase`（企业微信 API 基地址占位）、`authorizeEndpoint`、`corpSecret`、`allowedDomains`、`autoProvision`、`enabled`。在企业微信后台配置可信域名/授权回调域（`<Plugento 入口>/api/v1/auth/sso/<providerKey>/callback`）。用测试成员在企业微信内/扫码完成网页授权登录，确认登录成功、自动开通 `MEMBER`、审计 `auth.sso.login`。
3. **双向渠道**：管理端「企业接入 → 企业微信渠道」新增/编辑渠道：`channelKey`、名称、复用的企业微信应用（上一步身份提供方）、默认 Agent、`Callback Token`、`EncodingAESKey`、`enabled`。把回调地址 `<Plugento 入口>/api/v1/channels/wecom/<channelKey>/callback` 填入企业微信应用回调配置并保存通过 URL 校验。
4. **消息与 Run**：测试成员在企业微信应用单聊发送文本（如「你好，统计一下今天待办」），确认触发 Run 并把最终回复返回企业微信；发送「新会话」「取消」观察会话控制生效；确认审计 `channel.wecom.inbound` 与对应 Run 记录可查。
5. **确认卡**：配置一个需要确认的工具（例如已启用的 `memory_save` 或 community 插件工具 / `python_run`），触发工具确认：确认企业微信收到互动卡片（若消息卡片发送失败应降级为文本确认并记录 WARN）；**仅发起人**点击按钮/回复「同意」或「拒绝」生效，非发起人操作被拒；重复点击幂等；超时未操作自动拒绝并记录状态。
6. **过期/停用/异常**：停用渠道后回调返回 404；伪造签名/错误 Token/重复 MsgId 被拒且不重复触发 Run；重放旧消息不重复执行；观察日志无敏感信息（secret、token、明文消息体按既有脱敏策略）。
7. **多应用/网络**：若同机多个应用或反向代理，确认回调 URL 与 `receiveid=CorpID` 校验匹配；回调链路可经 nginx 正常转发（注意 `Token`/`EncodingAESKey` 加密保存不回显，编辑留空保持不变）。

### 3.3 通过标准

- [ ] 网页授权登录成功并自动开通/复用成员，审计与停用行为正确。
- [ ] 企业微信回调 URL 校验通过，文本消息触发 Run 并回复；指定指令有效；MsgId 幂等。
- [ ] 确认卡片/文本确认仅发起人可操作、幂等、超时拒绝；审计 `channel.wecom.confirm` 有记录；降级路径（卡片失败→文本）按预期记录 WARN。
- [ ] 管理端/接口不回显 `corpSecret`、`Callback Token`、`EncodingAESKey`；公开回调路径/返回值与规格一致。
- [ ] 验收记录填写 §7。

## 4. 钉钉 / 飞书渠道

### 4.1 当前覆盖状态

| 覆盖类型 | 内容 | 位置 |
| --- | --- | --- |
| 本地模拟已覆盖 | 钉钉：timestamp/sign HMAC-SHA256 验签、msgId 去重、消息触发 Run、community 工具文本确认「同意」后最终回复发到钉钉会话 Webhook、关闭模块回调/管理 404；飞书：challenge/token 校验、消息事件触发 Run、tenant_token + Bearer 调用开放平台 API 回复、`encryptKey` AES-256-CBC 解密 + `X-Lark-Signature` 验签、`verificationToken` 校验、id 去重；凭据 SecretBox 加密只写不回显 | `ImChannelIntegrationTest`（mock HTTP 服务） |
| **真环境待验收** | 真实钉钉机器人/企业内部应用回调签名与加解密、真实飞书开放平台事件订阅/权限/机器人能力、真实消息回复与确认文本、外网回调可达性、频控与错误码 | 执行下方 §4.2 |

### 4.2 验收步骤

1. **前置开关**：部署环境开启 `features.im-channel`（默认关闭）；管理端「系统设置」确认 `channels.confirmTimeoutSeconds`（默认 540）符合验收窗口。
2. **配置渠道**（管理端「组织管理 → 企业接入 → 钉钉 / 飞书渠道」，真实凭据由环境提供，不写入仓库）：
    - 钉钉：填写 `channelKey`、名称、可选默认 Agent、`signingSecret`（`<dingtalk-signing-secret>`）；在钉钉机器人/应用后台配置事件订阅回调地址 `<Plugento 入口>/api/v1/channels/dingtalk/<channelKey>/callback`。
    - 飞书：填写 `channelKey`、名称、可选默认 Agent、`appId`、`appSecret`、`verificationToken`、`encryptKey`（可选）、`apiBaseUrl`（默认官方地址，测试环境如用代理填占位）；在飞书开放平台配置事件订阅回调地址 `<Plugento 入口>/api/v1/channels/feishu/<channelKey>/callback`。
   - 启用渠道；`enabled=false` 或 `features.im-channel` 关闭时回调和接口返回 404。
3. **消息与 Run**：分别用钉钉、飞书测试账号单聊发送文本消息，确认触发 Run 并在对应会话返回最终回复；发送「新会话」「取消」；确认审计 `channel.dingtalk.inbound` / `channel.feishu.inbound` 可查，密钥不回显（响应仅 `hasSecret` 类字段）。
4. **文本确认**：触发需确认工具（如 community 插件工具/`memory_save`/`python_run`），确认渠道收到文本提示；发起人回复「同意」/「拒绝」生效（非发起人拒绝、重复回复幂等、超时按拒绝处理并记状态）；审计 `channel.dingtalk.confirm` / `channel.feishu.confirm`。
5. **验签与去重**：篡改签名/错误 token 被拒；重复消息 id 不重复触发 Run；飞书 challenge 校验返回正确；回调域名/协议与平台要求一致（HTTPS）。
6. **已知限制关注**：当前仅支持单聊文本（不支持互动卡片、群聊、主动推送）；钉钉/飞书渠道主动推送仅在「定时任务结果推送」（ADR-0081）范围内，需另按定时任务+安全验收。

### 4.3 通过标准

- [ ] 钉钉、飞书真实回调均通过平台配置校验（URL 验证/事件订阅），测试消息触发 Run 并成功回复。
- [ ] 文本确认流程、权限（仅发起人）、幂等、超时拒绝、审计、密钥不回显全部通过。
- [ ] 停用/关闭模块后公开回调返回 404，审计记录 `*_inbound` / `*_confirm` 正确写入且无敏感信息。
- [ ] 已知限制（群聊/卡片/主动推送）在验收记录中注明；验收记录填写 §7。

## 5. 外部 Agent 运行底座（ACP + Docker / OpenSandbox）

### 5.1 当前覆盖状态

| 覆盖类型 | 内容 | 位置 |
| --- | --- | --- |
| 本地模拟已覆盖 | 模块能力清单、内置底座补齐（`claude-code`/`codex`/`pi`）、底座 CRUD 与 `secretEnv` 不回显、Agent 选择运行底座、外部会话绑定、ACP 运行（文本/思考/计划/工具/输出/权限请求）、SSE 与 `session_events` 持久化、多轮 `session/load` 恢复与回放忽略、恢复被拒回退历史 prompt、底座停用后创建会话 400、审计；本地 `LOCAL` 沙箱用 `src/test/resources/fake_external_acp_agent.py` 假 ACP 进程 | `ExternalAgentIntegrationTest`、`AcpHarnessEngineTest`、`DefaultHarnessEngineTrimTest`、`SandboxLauncherTest`（LOCAL/DOCKER 参数隔离、会话目录与清理） |
| 本地模拟已覆盖（OpenSandbox 协议） | OpenSandbox 建箱/复用/续期/删除、metadata/entrypoint、API Key 头、execd 文件上传、WebSocket ACP 桥握手/帧/关闭、Code Interpreter 复用与 SSE 解析、超时销毁与清理（均基于本地 mock HTTP/WebSocket 服务，不依赖真实 OpenSandbox 服务） | `OpenSandboxBackendTest`、`OpenSandboxCodeSandboxRuntimeTest`、`docker/agent-runtime/plugento-acp-ws-bridge.test.mjs` |
| **真环境待验收** | 构建 `plugento-agent-runtime:latest` 镜像；真实 Docker 沙箱中 Claude Code / Codex / Pi ACP 进程启动与模型调用（`OPENAI_BASE_URL` 容器可达性）、多轮 `session/load`、权限档（`READ_ONLY`/`WORKSPACE_WRITE`/`FULL_AUTO`）、超时/取消杀容器、状态目录清理；真实 OpenSandbox（建议 ≥1.3）服务建箱/execd 代理/WebSocket 桥/销毁、`[server] eip` 与端口安全组、镜像拉取 | 执行下方 §5.2 / §5.3 |

### 5.2 验收步骤（Docker + ACP 外部底座）

1. **前置配置**（服务器 `EnvironmentFile`，600；占位值不入库）：
   - `PLUGENTO_EXTERNAL_AGENTS_ENABLED=true`（必填；关闭时接口/菜单 404 或不可见）
   - `PLUGENTO_EXTERNAL_DEFAULT_SANDBOX_MODE=DOCKER`（默认）
   - `PLUGENTO_EXTERNAL_DEFAULT_DOCKER_IMAGE=<镜像名:tag，如 plugento-agent-runtime:latest>`
   - `PLUGENTO_EXTERNAL_DOCKER_COMMAND=docker`（默认）
   - `PLUGENTO_EXTERNAL_DOCKER_NETWORK=bridge`（默认；容器需能访问模型 `OPENAI_BASE_URL`，如模型网关只监听宿主回环需按部署调整网络或监听地址）
   - `PLUGENTO_EXTERNAL_RUN_TIMEOUT_SECONDS=1800`（默认）、`PLUGENTO_EXTERNAL_WORKSPACES_DIR=data/external-workspaces`
    - Docker 守护进程可用，目标镜像已构建/可拉取：`docker build -t <image> --build-arg NODE_IMAGE=<node-image> --build-arg NPM_REGISTRY=<registry> docker/agent-runtime`（占位值按环境）。
2. **管理端检查**：登录管理端 →「能力接入 → 运行底座」可见且自动补齐 3 个内置底座（`claude-code`、`codex`、`pi`）；编辑底座填写 `OPENAI_BASE_URL`、`OPENAI_MODEL`、`OPENAI_API_KEY`（放入 `secretEnv`，保存后只显示键名，不回显明文；接口列表/详情不出现明文）；选择权限档（建议先 `READ_ONLY`/`WORKSPACE_WRITE`）、`sandboxMode=DOCKER`、启用。
3. **Agent 与会话**：在「Agent 市场」新建/编辑 Agent，运行底座选择 `claude-code`（或 `codex`/`pi`）；工作台选择该 Agent 新建会话（外部标签/底座显示正确）；发送消息观察流式输出、思考/工具事件、SSE 与 `session_events`；确认外部 Agent 不使用工作台技能/确认卡（权限由权限档与沙箱边界控制）。
4. **多轮与恢复**：同一会话继续发第二轮消息，验证 ACP `session/load` 恢复（状态目录挂载 `ws-<workspaceId>/agent-state/s-<sessionId>` → 容器 `/root`，0700；会话删除/磁盘清理后自动回退新会话并提示）；运行中取消/超时观察容器与进程树清理（`docker rm -f`），不残留容器。
5. **安全与审计**：`docker inspect` 复核容器参数（`--cap-drop ALL`、`no-new-privileges`、CPU/内存/PID 限制、不继承宿主环境、仅 `-e KEY` 注入声明 env、工作区隔离）；审计含 `external.*`、`agent.create/update/delete`、`run.*`，请求体无 `secretEnv` 明文；底座停用后创建会话返回 400 并清理残留。
6. **OpenSandbox 切换（可选）**：配置 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL=<opensandbox-base-url>` 与 `PLUGENTO_EXTERNAL_OPENSANDBOX_API_KEY=<api-key>`（🔒 只环境变量注入）、`PLUGENTO_EXTERNAL_OPENSANDBOX_BRIDGE_PORT=18765`、`..._CPU/MEMORY/TIMEOUT_SECONDS` 等；管理端「运行底座」沙箱模式出现 `OPENSANDBOX`；选择该模式验证建箱、附件上传、ACP WebSocket 桥（经 execd server-proxy 应用端口）、续期、删除会话/超时/TTL 销毁、端口段安全组收口；确认镜像内置桥脚本存在且 API Key 不入库/不写日志。

### 5.3 验收步骤（OpenSandbox 代码执行，可选）

1. 配置 `PLUGENTO_CODE_SANDBOX_ENABLED=true`（或管理端开启 `features.code-sandbox`）、`PLUGENTO_CODE_SANDBOX_RUNTIME=opensandbox`、`PLUGENTO_CODE_SANDBOX_OPENSANDBOX_URL=<opensandbox-base-url>`、`PLUGENTO_CODE_SANDBOX_OPENSANDBOX_API_KEY=<api-key>`、`..._IMAGE=opensandbox/code-interpreter:v1.1.0`（默认示例）、CPU/内存/TTL 默认值按 [security-and-config.md](security-and-config.md) §5.3.1。
2. 用绑定 `python_run` 的 NATIVE Agent 触发代码执行：验证按 `(workspace, run)` 复用沙箱与 Python 内核上下文、`/code/context` 重试、SSE 输出解析、stdout/stderr 截断、超时销毁、Run 结束/30 分钟清理、不发送平台凭据、工具确认卡生效（`python_run` 默认需确认）。
3. 对比默认 Docker 后端（`PLUGENTO_CODE_SANDBOX_RUNTIME=docker`、`--network none` 等）确认默认关闭/切换不影响未开启环境。

### 5.4 通过标准

- [ ] 运行底座模块开启后管理端可见；底座/Credential 配置无明文回显；未开启时菜单/接口 404（或不可见）。
- [ ] 真实 Docker 沙箱内至少 1 个 ACP 底座完成单轮 + 多轮交互，SSE 与持久化事件完整；取消/超时清理容器与状态目录符合预期。
- [ ] 安全参数（cap-drop、no-new-privileges、资源限制、环境变量白名单/secretEnv 注入、工作区隔离）通过 `docker inspect` 复核。
- [ ] 如验收 OpenSandbox：真实服务建箱/复用/续期/销毁与 execd 代理 WebSocket 桥全流程通过；API Key 仅环境变量注入、不入库/不写日志；代码执行 OpenSandbox 后端按 §5.3 通过或明确记为「待验」。
- [ ] 验收记录填写 §7；已知限制与后续项写入发布说明。

## 6. 已知限制与待验收项（如实记录）

- **OIDC**：仅本地假 IdP / `tools/mock-oidc` 覆盖；真实 IdP 兼容性（不同厂商的 issuer/claims/JWKS/单点登出/HTTPS 证书链）需真环境验收。
- **企业微信**：网页授权可信域名/回调域需完成企业微信后台配置与域名备案；真实企微 API 限流、卡片消息回执、JS-SDK 相关能力需真环境验证。
- **钉钉/飞书**：首期仅单聊文本，不支持互动卡片、群聊与主动推送；真实开放平台事件订阅、加解密与权限申请需真环境验收。
- **外部 Agent（ACP）**：Docker 沙箱默认为 `bridge` 网络，模型网关需容器可达；外部底座未上报 token 时暂不参与配额计量；外部底座暂不把产物写回工作台「产出文件」列表；真实 Claude Code/Codex/Pi 适配器需在目标环境验证镜像构建、认证与模型调用。
- **OpenSandbox**：仅 mock HTTP/WebSocket 测试覆盖协议；真实 OpenSandbox 服务版本（建议 ≥1.3）、`[server] eip` 配置、端口安全组放行与镜像拉取需真环境验收。
- **其他**：真实多人并发压测（smoke/ramp/soak）与恢复演练仍待隔离环境按 [slo-baseline.md](../../scripts/loadtest/slo-baseline.md) / [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md) 执行并记录。

## 7. 验收结果记录模板（脱敏，不写真实地址/凭据）

> 状态：**待执行（真环境）**。每项执行后填写；未执行保持「待验」，不得预填通过。

| 验收项 | 覆盖方式 | 目标环境/版本（脱敏） | 执行日期 / 执行人 | 结果（通过/失败/阻塞/待验） | 证据摘要（脱敏日志/截图/Issue） | 问题与处理 |
| --- | --- | --- | --- | --- | --- | --- |
| OIDC 真实 IdP 登录 | 真环境待验 | `<环境类型>` / `0.0.1-rc.5` | `<YYYY-MM-DD>` / `<name>` | 待验 | `<如 auth.sso.login 审计条数、跳转链路>` | `<...>` |
| OIDC 异常/停用/域名白名单 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| 企业微信网页授权登录 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| 企业微信双向渠道消息/确认/超时 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| 钉钉渠道消息/文本确认 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| 飞书渠道消息/文本确认 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| ACP 外部底座（Docker，单轮/多轮） | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| ACP 取消/超时/清理与安全参数复核 | 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| OpenSandbox 外部底座（可选） | mock 已覆盖 / 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| OpenSandbox 代码执行（可选） | mock 已覆盖 / 真环境待验 | 同上 | 同上 | 待验 | `<...>` | `<...>` |
| 本地自动化回归 | 本地模拟已覆盖 | CI / 测试库 | `<YYYY-MM-DD>` | `<通过/失败>` | 对应集成测试与单元测试结果（不含真实地址凭据） | `<...>` |

### 7.1 本地覆盖证据索引（供验收前复核，不代表真环境通过）

- `SsoIntegrationTest`：OIDC 与企业微信网页授权登录、state/PKCE、回调签发会话、自动开通 MEMBER、停用拒绝与审计。
- `WeComChannelIntegrationTest`：企业微信双向渠道回调验签解密、MsgId 去重、消息触发 Run、互动卡片按钮确认、越权拒绝、文本确认、超时自动拒绝、停用 404 与审计。
- `ImChannelIntegrationTest`：钉钉/飞书渠道验签/解密/挑战校验、消息触发 Run、community 工具文本确认、回复与消息去重。
- `ExternalAgentIntegrationTest`：外部 Agent 模块能力、底座 CRUD、ACP 运行事件、SSE 与事件持久化、多轮 `session/load`、恢复回退、停用 400 与审计。
- `OpenSandboxBackendTest` / `OpenSandboxCodeSandboxRuntimeTest`：OpenSandbox 协议 mock（建箱/复用/续期/删除、文件 API、WebSocket 桥、Code Interpreter）。
- `tools/mock-oidc`：Mock OIDC 联调工具（非真实 IdP 兼容性验证）。
- `docker/agent-runtime/plugento-acp-ws-bridge.test.mjs`：ACP WebSocket 桥本地自检。

## 8. 关联文档

- [security-and-config.md](security-and-config.md)：凭据加密、回调验签、外部运行底座与 OpenSandbox 安全边界、环境变量默认值
- [testing-and-delivery.md](testing-and-delivery.md) §1：测试分层与本地自动化覆盖
- [upgrade-backup-restore-runbook.md](upgrade-backup-restore-runbook.md)：升级/备份/恢复/回滚与就绪基线
- [release-checklist-0.0.1.md](release-checklist-0.0.1.md)：0.0.1 正式版发布检查表
- [docs/manual/guide/admin/access.md](../../docs/manual/guide/admin/access.md)、[external-runtime.md](../../docs/manual/guide/admin/external-runtime.md)、[runtime-capabilities.md](../../docs/manual/guide/runtime-capabilities.md)：管理端业务操作手册
