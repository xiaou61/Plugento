# ADR-0078 · 压测 SLO v1 与发版前 E2E 固定流程

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[testing-and-delivery](../operations/testing-and-delivery.md)、[ADR-0072](ADR-0072-deployment-topology-single-instance.md)、[ADR-0058](ADR-0058-observability-module-and-realtime-dashboard.md)

## 背景

主题 #111/#112 要求拍板 SLO 并补齐核心链路 E2E：此前 `scripts/loadtest/slo-baseline.md` 只是 v0 草稿（仅 smoke 默认阈值），
`k6-chat-flow.js` 只覆盖「登录 → 建会话 → 发起 Run」且不等待终态、不清理会话；`frontend/e2e` 只有零依赖登录→建会话→删会话 smoke
与 Playwright 管理端登录用例，未定义发版前固定执行流程；真多人压测报告尚未在隔离环境执行入库。0.0.1 的部署前提已在 ADR-0072
定为单后端实例。

## 决策

### 1. SLO v1（`scripts/loadtest/slo-baseline.md`）

- **可用性**：核心接口（登录、会话列表、建会话、发起 Run、删除会话）流程失败率 `< 1%`（k6 `chat_flow_fail_rate`、`checks > 0.99`）。
- **交互延迟**：`POST /api/v1/sessions/{id}/runs` 响应 p95 `< 2s`（`run_start_duration`）。
- **端到端**：Run 从发起到终态（COMPLETED）p95 `< 30s`（默认/测试桩模型口径；真实供应商模型在报告注明并单独校准，`run_terminal_duration`）。
- **参考延迟**：登录 p95 `< 500ms`、列表类 p95 `< 300ms`（参考目标，非阻断阈值）。
- **稳定性**：50 VU × 30min soak 无 OOM/连接泄漏、内存与连接池无持续增长（待首轮压测记录）。
- **容量参考**：单实例基线验证起点 50 VU，阶梯 ramp（50/100/200）找拐点后按报告更新（ADR-0072）。
- 沿用 Trace/过载约束（ADR-0058）：Trace 写入额外延迟 p99 < 5ms/步或 < 1~2% 端到端；过载只丢普通 trace 明细，不丢 Run 状态/错误/确认/汇总。
- **压测脚本**：`scripts/loadtest/k6-chat-flow.js` 扩展为 登录 → 会话列表 → 新建会话（可选 `LOADTEST_AGENT_ID`）→ 发起 Run →（默认 `LOADTEST_WAIT_RUN=true`）轮询终态 → 删除会话；支持 `LOADTEST_USERS` 多用户池、`LOADTEST_RUN_TIMEOUT_MS`；阈值与 SLO v1 一致（等待终态时启用 `run_terminal_duration` 阈值）。
- **报告**：首轮真多人压测（smoke/ramp/soak）须在隔离环境执行，按 `slo-baseline.md` 模板把脱敏汇总（并发/吞吐/延迟/错误率/资源/结论）入库 `scripts/loadtest/reports/`，不得写入地址/账号/口令/Key；数值校准变更需同步本 ADR。

### 2. 发版前 E2E 固定流程（`frontend/e2e/README.md`）

- 因浏览器与已部署实例成本，Playwright 不接入 CI，而是明确为**发版前固定执行流程**：
  1. 隔离/预发实例就绪（健康检查 UP），测试账号由环境变量提供；
  2. 零依赖 API smoke：`node frontend/e2e/smoke.mjs`（登录 → 会话列表 → 建会话 → 可选 `E2E_RUN_FLOW=1` 发起 Run 并等待终态 COMPLETED → 删除会话）；
  3. Playwright：`frontend/e2e` 下 `pnpm test`（现有 `admin-login.spec.ts` 管理端登录导航）；
  4. 手工工作台/管理端核心链路按 `testing-and-delivery.md` §1.4 逐项过；
  5. 清理测试数据（smoke 自删会话；手工用例创建的成员/会话/Webhook 等删除或停用），记录结果到发布说明/PR，缺陷另开 issue。
- `smoke.mjs` 扩展：新增会话列表归属校验与可选 `E2E_RUN_FLOW=1`（`E2E_AGENT_ID`、`E2E_RUN_TIMEOUT_MS`）Run 全链路。

### 3. 尚未完成（诚实记录）

- 真多人并发压测报告（smoke/ramp/soak）尚未在隔离环境执行；SLO v1 为 `0.0.1-rc.5` 首轮基线，待报告补入后校准。
- 外部环境联调验收（真实 OIDC IdP、企微/钉钉/飞书、ACP、OpenSandbox）与更多 Playwright 浏览器用例仍未完成。

## 后果

- 正面：SLO 数值与 k6 指标一一对应、可执行可复核；压测脚本覆盖完整会话/Run 生命周期并清理会话；E2E 有明确的发版前固定流程与数据清理约定，成本可控。
- 代价：SLO v1 尚无真多人压测数据背书，数值偏保守并明确标注待校准；Playwright 依赖发版前人工执行。
- 约束：压测仅限隔离环境；报告与 E2E 输出不得含真实地址/凭据/模型 Key。

## 备选方案与否决原因

- 把 Playwright 接入 CI：需要 CI 内起完整后端 + 浏览器 + 模型桩/真实模型，维护成本高且易抖动，0.0.1 阶段以发版前固定流程替代。
- 等真多人压测后再拍 SLO：阻塞脚本与 E2E 收口；先落 SLO v1 基线，压测后按流程校准。

## 参考

- [testing-and-delivery.md](../operations/testing-and-delivery.md)
- [ADR-0072 0.0.1 部署拓扑](ADR-0072-deployment-topology-single-instance.md)
- [ADR-0058 可观测性模块与实时监控大盘](ADR-0058-observability-module-and-realtime-dashboard.md)
