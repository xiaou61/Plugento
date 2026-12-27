# Plugento 外部 Agent 运行底座镜像

该镜像供管理端「运行底座」使用：外部 Agent（Claude Code / Codex / Pi）在 Docker 沙箱中通过 ACP 执行，模型走 OpenAI 兼容接口。

## 构建

```bash
docker build -t plugento-agent-runtime:latest \
  --build-arg NODE_IMAGE=node:22-bookworm-slim \
  --build-arg NPM_REGISTRY=https://registry.npmjs.org \
  docker/agent-runtime
```

国内环境可把 `NODE_IMAGE` 换成可用镜像源（如 `docker.m.daocloud.io/library/node:22-bookworm-slim`）、`NPM_REGISTRY` 换成 `https://registry.npmmirror.com`；如构建环境访问 Debian 源较慢，可按需替换 apt 源。镜像内 5 个 npm 依赖默认锁定到 Dockerfile 中的 `*_VERSION` ARG，需要升级时显式覆盖对应构建参数。

## 运行底座约定（在管理端「运行底座」页配置）

| 底座 | 容器内命令 | 必填环境变量 | 说明 |
| --- | --- | --- | --- |
| Claude Code | `plugento-claude-acp.sh` | `OPENAI_BASE_URL`、`OPENAI_MODEL`、`OPENAI_API_KEY`（secretEnv） | 通过 OpenClaude 兼容层接入 OpenAI 兼容接口；适配器 `@zed-industries/claude-code-acp` |
| Codex | `plugento-codex-acp.sh` | 同上 | 写入 `~/.codex/config.toml`，走 Responses API |
| Pi | `plugento-pi-acp.sh` | 同上 | 写入 `~/.pi/agent/models.json` 与 `settings.json`（开启 `quietStartup`，避免启动横幅混入回复） |

- `OPENAI_BASE_URL` 需要指向 OpenAI 兼容的 `/v1` 地址（例如自建/线上模型网关的 `.../v1`）。
- `OPENAI_API_KEY` 放入「密钥环境变量」，加密保存且不回显。
- Docker 沙箱默认网络 `bridge`，容器需能访问 `OPENAI_BASE_URL`；若模型网关只监听宿主回环地址，可在部署环境把 `PLUGENTO_EXTERNAL_DOCKER_NETWORK` 设为 `host` 或让网关监听容器可达地址。
- Claude 适配器固定使用 `@zed-industries/claude-code-acp` + `CLAUDE_CODE_EXECUTABLE=/usr/local/bin/openclaude`（新版 `@agentclientprotocol/claude-agent-acp` 与 OpenClaude 存在兼容问题）。

## OpenSandbox 远程沙箱后端（可选，ADR-0036 A2）

默认沙箱模式仍是 `DOCKER`；配置 `PLUGENTO_EXTERNAL_OPENSANDBOX_URL`（及可选的 API Key）后，管理端「运行底座」会多出 `OPENSANDBOX` 沙箱模式，沙箱由外部 OpenSandbox 服务（建议 ≥ 1.3）创建并复用本镜像。

- 镜像内置 ACP WebSocket 桥 `/usr/local/bin/plugento-acp-ws-bridge.mjs`（Node，无第三方依赖）；OpenSandbox 沙箱的 entrypoint 启动该桥（默认端口 18765），每条 WebSocket 连接读取 `/workspace/.plugento-acp.json` 中写入的命令与环境变量，启动一个 ACP 底座进程。
- 应用侧经 OpenSandbox 应用端口 endpoint（`use_server_proxy=true` 的 execd 反向代理）以 WebSocket 对接；附件经 execd 文件 API 上传到 `/workspace`。
- OpenSandbox server 配置需设置 `[server] eip` 为外部可达地址，并建议对沙箱端口段做安全组收口；详见 `spec/operations/security-and-config.md`。
