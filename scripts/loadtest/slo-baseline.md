# 压测基线与 SLO v1（ADR-0078）

状态：**SLO v1 已拍板**（2026-12-30）。部署前提为 **0.0.1 单后端实例**（ADR-0072）；下表数值是首轮校准基线——
真多人并发压测报告需在隔离环境执行 `k6-chat-flow.js` 后按模板补入 `scripts/loadtest/reports/`（只入库脱敏汇总，
不含任何地址/账号/口令/模型 Key）。

## SLO v1

| 维度 | 指标 | SLO v1 目标 | k6 指标 / 来源 |
| --- | --- | --- | --- |
| 可用性 | 核心接口（登录、会话列表、建会话、发起 Run、删除会话）流程失败率 | < 1% | `chat_flow_fail_rate`、`checks` |
| 交互延迟 | `POST /api/v1/sessions/{id}/runs` 响应 p95 | < 2s | `run_start_duration` |
| 端到端 | Run 从发起到终态（COMPLETED）p95 | < 30s（默认/测试桩模型口径；真实供应商模型按报告注明并单独校准） | `run_terminal_duration` |
| 参考延迟 | 登录 p95 < 500ms；列表类接口 p95 < 300ms | 参考目标（非阻断阈值） | `http_req_duration{name:...}` |
| 稳定性 | 50 VU × 30min soak：无 OOM/连接泄漏，内存与连接池无持续增长 | 待首轮压测记录 | JVM / Hikari 指标 |
| 容量参考 | 单实例基线验证起点 50 VU；阶梯 ramp 找拐点后按报告更新 | 0.0.1 单实例（ADR-0072） | 压测报告 |

### Trace 与过载约束（沿用 ADR-0058 / 候选口径）

- 追踪写入额外延迟 p99 < 5ms/步，或 < 1~2% 端到端耗时。
- 压测中 Run 状态/汇总零丢失、零错乱；队列积压可恢复。
- 过载降级：状态/错误/人工确认/汇总必须保留，仅采样丢弃普通健康 trace 明细并报警。
- Trace 写入不打满业务连接池，不拖慢登录/会话接口。

## 脚本与阈值

`scripts/loadtest/k6-chat-flow.js` 每轮：登录 → 会话列表 → 新建会话（可选 `LOADTEST_AGENT_ID`）→ 发起 Run →
（默认 `LOADTEST_WAIT_RUN=true`）轮询终态至 COMPLETED/FAILED/CANCELLED → 删除会话；支持 `LOADTEST_USERS` 多用户池与
`LOADTEST_RUN_TIMEOUT_MS`。默认阈值与上表一致：`checks>0.99`、`chat_flow_fail_rate<0.01`、
`run_start_duration p(95)<2000`、`run_terminal_duration p(95)<30000`（等待终态时生效）。

## 分级场景

| 场景 | 参数 | 目的 |
| --- | --- | --- |
| smoke | `VUS=1~10 DURATION=30s` | 链路可用、指标可采、阈值不破 |
| ramp | 分批 `VUS=50 / 100 / 200`，每批 2~3min | 找单实例拐点与错误率突增点 |
| soak | `VUS=50 DURATION=30m` | 内存 / GC / 连接池 / Trace 队列稳定性 |

> 仅对隔离测试环境执行（不要对生产库跑并发）；账号与模型配置由环境变量/服务器本机提供，不写入仓库。

## 首轮压测报告模板（待补）

| 项 | 内容 |
| --- | --- |
| 版本/部署形态 | `0.0.1-rc.5`、单后端实例、模型来源（测试桩/供应商） |
| 场景与参数 | VUS、DURATION、用户池规模、是否等待 Run 终态 |
| 吞吐与延迟 | 请求总数、`http_req_duration` p50/p95/p99、`run_start_duration` p95、`run_terminal_duration` p95 |
| 错误与降级 | `chat_flow_fail_rate`、`checks`、Trace 丢弃/积压、错误码分布 |
| 资源 | CPU/内存/GC、Hikari 活跃/等待连接、JVM 线程 |
| 结论 | 是否满足 SLO v1、拐点与容量建议、需修复问题（另开 issue） |

## 尚未完成

- 真多人并发压测（smoke/ramp/soak）报告：待在隔离环境执行后按上表补入；SLO v1 数值据报告校准（变更需更新本文件与 ADR-0078）。

## 发版门禁（ADR-0094）

隔离环境执行 k6 后，用 `--summary-export` 导出 JSON 并运行：

```bash
node scripts/loadtest/check-slo.mjs reports/smoke.json
```

脚本按上表 SLO v1 阈值（`checks rate >= 0.99`、`chat_flow_fail_rate < 0.01`、`run_start_duration p95 < 2000ms`、存在时 `run_terminal_duration p95 < 30000ms`）逐项判定并打印 PASS/FAIL；任一违规或缺少核心指标退出码为 1。管理端「性能与 SLO」页（`/api/v1/admin/observability/performance`）使用同一组默认阈值（`plugento.observability.slo.*`）判定窗口内 Run / 模型 / Agent 分位数并展示 `sloBreached`。

## 容量与拐点报告（ADR-0098）

`k6-capacity.js`（ramp/soak）+ `analyze-capacity.mjs` 可按档位生成容量与拐点 Markdown 报告（默认阈值对齐上表 SLO v1，
可用 `CAPACITY_*` 环境变量覆盖）；首个违规阶段即拐点，报告给出建议容量上界与 soak 摘要。隔离环境真多人压测的结果数字
与拐点结论仍待执行后按 [report-template.md](report-template.md) 填入 `scripts/loadtest/reports/`，仓库不预填。
