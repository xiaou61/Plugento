# 运行底座（可选）

> 本页只在部署开启了外部 Agent 运行底座模块后出现（「能力接入 → 运行底座」）。它管理「外部 Agent」（如 Claude Code、Codex、Pi）的运行配置：外部底座在 Docker 云端沙箱中执行，不占用 Plugento 的 14 个槽位。

![运行底座：内置 Claude Code、Codex、Pi 底座](/images/11-runtimes.png)

## 列表与内置底座

列表显示每个底座的名称/Key、协议与沙箱方式、权限档、容器内启动命令/镜像、状态与编辑/删除。

模块开启后首次访问会自动补齐三个内置底座：

| 底座 Key | 名称 | 容器内入口 |
| --- | --- | --- |
| `claude-code` | Claude Code | `plugento-claude-acp.sh` |
| `codex` | Codex | `plugento-codex-acp.sh` |
| `pi` | Pi | `plugento-pi-acp.sh` |

三者都通过环境变量 `OPENAI_BASE_URL`、`OPENAI_MODEL` 与密钥 `OPENAI_API_KEY` 连接 OpenAI 兼容接口，由管理员在编辑弹窗里填写。

## 编辑运行底座

新增/编辑弹窗包含：

- 底座 Key、名称、图标、分类、简介；
- Docker 容器内启动命令、Docker 镜像（默认 `plugento-agent-runtime:latest`）；
- **权限档**：`READ_ONLY`（只读）、`WORKSPACE_WRITE`（读写工作区）、`FULL_AUTO`（全自动）；
- 普通环境变量（env）与密钥环境变量（secretEnv，加密保存、只写不回显）；
- 是否启用。

**沙箱模式**：选项来自部署配置——默认只有 `DOCKER`；部署配置了 OpenSandbox 地址（`PLUGENTO_EXTERNAL_OPENSANDBOX_URL`）后会出现 `OPENSANDBOX`（远程沙箱，每会话复用、镜像需包含 `plugento-agent-runtime` 内置的 ACP WebSocket 桥，默认 `plugento-agent-runtime:latest` 已包含）。

## 使用外部底座

在「Agent 市场」新建或编辑 Agent 时，在「基本信息」步骤的运行底座下拉里选择对应外部底座即可。之后：

- 工作台里该 Agent 带 **外部** 标签，顶栏显示「外部 Agent · 底座：<底座 Key>」；
- 每次运行都在独立的会话工作区中、经 Docker 沙箱执行（只挂载工作区，限制权限与资源，默认超时 600 秒）；
- 执行过程同样以流式文本和工具卡片展示，运行记录与审计同样可查；
- 外部 Agent 不使用工作台技能与确认卡，工具能否自动执行由上述**权限档**和沙箱边界决定；
- 外部底座暂不把产物写回工作台「产出文件」列表。

权限档的选择建议：只做查询分析用 `READ_ONLY`；需要生成/修改文件用 `WORKSPACE_WRITE`；确认运行环境隔离可信时才用 `FULL_AUTO`。
