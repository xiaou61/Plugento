# scripts/e2e · 线上 API 全功能回归

`api-e2e.mjs` 是针对**已部署 Plugento 环境**的 `/api/v1` 全功能自动化回归脚本（72 个检查点），覆盖认证、管理端只读接口、平台设置、成员/Agent/会话、协作角色矩阵、聊天/编辑/撤回/`@` 提及、通知、公开分享、会话 SSE、文件、ACL、跨工作区、知识库 Phase 3、记忆、HTML 产物、MCP 网关、审计与 Trace。零 npm 依赖，Node 18+ 直接运行。

## 前置条件

- 本机 Node 18+（使用内置 `fetch`）与 `ssh` 客户端。
- 能通过 ssh 登录部署机（默认 ssh 别名 `quick-server`，可用 `E2E_SSH_HOST` 覆盖）。
- 部署机上存在：
  - `/opt/plugento-app/ADMIN_CREDENTIALS.txt`：首行格式 `用户名 / 密码`，用于管理员登录；
  - `/opt/plugento-app/MYSQL_ROOT_PASSWORD.txt`：MySQL root 密码（脚本经 ssh 执行少量 SQL 准备跨工作区/initiator 断言与清理）；
  - MySQL 监听 `127.0.0.1:3308`、库名 `plugento`；
  - `python3`（用于在部署机回环临时起一个 `http-json` 文档源）。
- 被测实例地址必须通过 `E2E_BASE` 提供，脚本不在仓库里写死部署机地址。

## 用法

```bash
E2E_BASE=https://<host>:<port> E2E_SSH_HOST=quick-server node scripts/e2e/api-e2e.mjs
```

不用 ssh 读取管理员凭据时，可显式覆盖：

```bash
E2E_BASE=https://<host>:<port> \
E2E_ADMIN_USER='<admin-user>' E2E_ADMIN_PASSWORD='<admin-password>' \
node scripts/e2e/api-e2e.mjs
```

### 环境变量

| 变量 | 必填 | 默认 | 说明 |
| --- | --- | --- | --- |
| `E2E_BASE` | 是 | — | 被测实例地址，如 `https://<host>:<port>`；缺失时脚本以退出码 2 结束 |
| `E2E_SSH_HOST` | 否 | `quick-server` | 部署机 ssh 别名/主机 |
| `E2E_ADMIN_USER` / `E2E_ADMIN_PASSWORD` | 否 | ssh 读取 `ADMIN_CREDENTIALS.txt` | 管理员凭据覆盖，两个都设置才生效 |

其余环境相关值集中在脚本顶部常量：`REMOTE_APP_DIR`（默认 `/opt/plugento-app`）、`MYSQL_HOST` / `MYSQL_PORT`（`127.0.0.1` / `3308`）/ `MYSQL_DB`（`plugento`）、`REMOTE_SQL_FILE`、`REMOTE_SOURCE_DIR` 与 `SOURCE_SERVER_PORT`（`18777`）。换环境时直接改这些常量即可。

## 结果文件

- 运行结果写入脚本同目录的 `api-results.json`：`{ base, run, elapsedMs, total, passed, failed, skipped, results[] }`，`results[]` 每项为 `{ area, name, status, detail }`（`status` 为 `PASS` / `FAIL` / `SKIP`）。
- 该文件是运行产物，不要提交到仓库。
- 退出码：`0` 全部通过（允许 SKIP）；`1` 存在失败检查点；`2` 缺少 `E2E_BASE` 或脚本异常中断（FATAL）。

## SKIP 与数据清理

- 模型上游不可用时（如模型路由网关返回 503/502），依赖真实模型完成 Run 的检查点会记 `SKIP` 而不是失败；不依赖模型成功的权限、消息、SSE、配额等断言照常执行。2026-12-25 线上中测为 72 检查点：67 通过 / 0 失败 / 5 项模型上游 503 阻塞跳过。
- 脚本会创建测试成员、会话、知识库、文档源、ACL、跨区工作区等数据，结束时尽力清理；仍请只在测试/演示环境运行，不要对生产数据环境执行。
- 脚本结束时还会关闭部署机上临时启动的 `http.server` 并清理 `/tmp/e2e-kbsrc`；每次 SQL 调用会覆盖部署机上的 `/tmp/e2e-sql.sql`。
