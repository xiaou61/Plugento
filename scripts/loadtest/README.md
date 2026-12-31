# 压测脚本（k6）

## 运行

```bash
k6 run scripts/loadtest/k6-chat-flow.js \
  -e BASE_URL=http://localhost:8080 \
  -e LOADTEST_USERNAME='<username>' \
  -e LOADTEST_PASSWORD='<password>' \
  -e VUS=10 -e DURATION=30s
```

- 脚本流程：登录 → 会话列表 → 新建会话（可指定 `LOADTEST_AGENT_ID`）→ 发起 Run → 轮询 Run 终态（默认开启）→ 删除会话；
  记录 `run_start_duration`、`run_terminal_duration`、`chat_flow_fail_rate`、`checks`。
- 多用户池：`-e LOADTEST_USERS='user1:pass1,user2:pass2'`（按 VU 轮询，优先于单账号）。
- 可选环境变量：`LOADTEST_AGENT_ID`、`LOADTEST_WAIT_RUN=false`、`LOADTEST_RUN_TIMEOUT_MS=30000`、`LOADTEST_SLEEP=1`。
- 阈值对应 **SLO v1**（见 `slo-baseline.md` 与 ADR-0078）：`checks>0.99`、`chat_flow_fail_rate<0.01`、
  `run_start_duration p(95)<2000`；等待终态时另校验 `run_terminal_duration p(95)<30000`。
- 仅供隔离环境使用；不要对生产库直接跑高并发。`LOADTEST_USERNAME` / `LOADTEST_PASSWORD`（或 `LOADTEST_USERS`）
  必须由环境提供（缺失会报错），不写入仓库。

## 分级场景

| 场景 | 参数 | 目标 |
| --- | --- | --- |
| smoke | 1–10 VU / 30s | 链路可用、指标可采、SLO v1 阈值不破 |
| ramp | 50 / 100 / 200 VU 分档各 2–3min | 找单实例拐点；p95/p99、队列滞后、丢弃数 |
| soak | 50 VU / 30–60min | 内存/GC/连接池稳定 |

> 真多人压测报告尚待隔离环境执行后按 `slo-baseline.md` 模板补入。

## SLO 发版门禁（ADR-0094）

k6 运行时加 `--summary-export` 输出 JSON，再用 `check-slo.mjs` 校验 SLO v1 阈值：

```bash
k6 run scripts/loadtest/k6-chat-flow.js \
  -e BASE_URL=http://localhost:8080 \
  -e LOADTEST_USERNAME='<username>' -e LOADTEST_PASSWORD='<password>' \
  -e VUS=10 -e DURATION=30s \
  --summary-export reports/smoke.json
node scripts/loadtest/check-slo.mjs reports/smoke.json
```

- 默认校验：`checks rate >= 0.99`、`chat_flow_fail_rate < 0.01`、`run_start_duration p95 < 2000ms`；报告含 `run_terminal_duration` 时校验 `p95 < 30000ms`。
- 可用环境变量覆盖阈值：`SLO_CHECKS_RATE`、`SLO_FLOW_FAIL_RATE`、`SLO_RUN_START_P95_MS`、`SLO_RUN_TERMINAL_P95_MS`。
- 退出码 `0` 表示全部通过；任一阈值违规或缺少核心指标退出 `1`，可直接串在发版脚本 / 发布检查表中作为门禁（仅对隔离测试环境执行，勿对生产库跑高并发）。
