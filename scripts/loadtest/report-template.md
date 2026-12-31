# 压测报告模板（脱敏汇总）

> 复制到 `scripts/loadtest/reports/<版本>-<场景>-<YYYYMMDD>.md` 后填写；**数据与凭据不入库**：不要写真实地址/域名/端口、账号、口令、Token、API Key、连接串、内部库名、完整请求/响应正文或含用户数据的日志。未执行的项目保持「待执行」，不得预填数字。

## 1. 基本信息

| 项 | 内容 |
| --- | --- |
| 版本 | `<0.0.1-rc.5>` |
| 部署形态 | 单后端实例（ADR-0072）；后端规格 `<vCPU / 内存>`；MySQL `<版本/实例规格，脱敏>`；是否配置 Redis（Trace/集群/MCP 网关）`<是/否>` |
| 模型来源 | `<测试桩 / 受控模型 / 供应商模型（不写 Key 与真实端点）>` |
| 执行环境 | `<隔离测试环境类型>`（不写地址） |
| 执行日期 / 执行人 | `<YYYY-MM-DD>` / `<name>` |
| 目标场景 | `LOADTEST_FLOW=<chat/sse/confirm/collab/workflow/knowledge>` |
| 参数 | `VUS=<n>`、`DURATION=<s/min>`、用户池规模 `<n>`、`LOADTEST_WAIT_RUN/WAIT_MODE=<...>`、`LOADTEST_SLEEP=<n>` |
| 目标版本 SLO | SLO v1（[slo-baseline.md](slo-baseline.md) / ADR-0078） |

## 2. 结果汇总

| 维度 | 指标 | 实测值 | SLO v1 目标 | 是否满足 |
| --- | --- | --- | --- | --- |
| 可用性 | `chat_flow_fail_rate`（或场景失败率） | `<...>` | `< 1%` | `<是/否>` |
| 可用性 | `checks` 通过率 | `<...>` | `> 99%`（>0.99） | `<是/否>` |
| 交互延迟 | `run_start_duration` p95 | `<ms>` | `< 2000ms` | `<是/否>` |
| 端到端 | `run_terminal_duration` p95 | `<ms>` | `< 30000ms`（测试桩/默认模型口径；真实供应商模型注明并单独校准） | `<是/否>` |
| SSE（可选） | `sse_run_duration` p95 | `<ms>` | `< 30000ms`（与端到端同口径，场景指标） | `<是/否>` |
| 确认（confirm） | `confirm_wait_duration` p95 / `confirm_decision_duration` p95 | `<ms>` / `<ms>` | 等待 `< 30000ms`（与端到端同口径） | `<是/否>` |
| 协作（collab） | `branch_fork_duration` p95 | `<ms>` | 参考指标（不设硬阈值） | `<记录>` |
| 工作流（workflow） | `workflow_run_duration` p95 / `workflow_approve_duration` p95 | `<ms>` / `<ms>` | 参考指标（不设硬阈值） | `<记录>` |
| 知识库（knowledge） | `knowledge_search_duration` p95 | `<ms>` | 参考指标（不设硬阈值） | `<记录>` |
| 参考延迟 | 登录 p95 / 列表 p95 | `<ms>` / `<ms>` | 参考：登录 `<500ms`、列表 `<300ms` | `<记录>` |
| 吞吐 | 请求总数 / RPS | `<...>` | 记录并对照容量 | `<记录>` |
| 请求延迟 | `http_req_duration` p50 / p95 / p99 | `<ms>` / `<ms>` / `<ms>` | 记录 | `<记录>` |

## 3. 错误与降级

| 项 | 内容 |
| --- | --- |
| 错误率与状态码分布 | `<如 200/4xx/5xx/超时占比>` |
| 失败场景与样本 | `<如登录失败、Run 超时、确认未到、工作流未审批等>` |
| Trace 管线（管理端 `observability/overview` pipeline） | `enqueued=<n>`、`dropped=<n>`、`sampledOut=<n>`、`written=<n>`、`failedBatches=<n>`、`storeAvailable=<true/false>` |
| 限流/配额触发 | `<429/配额提示次数、对应接口>` |
| 告警日志摘要 | `<如 Trace 批量写入连续失败、队列丢弃、连接池等待、Redis 降级等日志关键字与次数>` |

## 4. 资源占用

| 项 | 内容 |
| --- | --- |
| CPU | 峰值 `<...>` / 平均 `<...>` |
| 内存 / 堆 / GC | RSS/堆峰值 `<...>`、Full GC 次数与停顿 `<...>` |
| Hikari 连接池（业务 / Trace） | 活跃/空闲/等待峰值 `<...>` |
| JVM 线程 / 虚拟线程 | 峰值 `<...>` |
| SSE 在线连接数 | 峰值 `<...>`；nginx 连接与 worker 状态 `<...>` |
| 磁盘/IO | MySQL/日志/附件目录增长 `<...>` |

## 5. 稳定性（soak 适用）

| 项 | 内容 |
| --- | --- |
| 时长 | `<30/60min>` |
| 内存/连接/线程趋势 | `<稳定/持续增长，附首尾对比>` |
| 重启/崩溃/泄漏 | `<无/有，说明>` |

## 6. 结论与跟进

- 是否满足 SLO v1：`<是/否/有条件>`
- 单实例容量拐点与建议（ramp）：`<...>`（可用 `node scripts/loadtest/analyze-capacity.mjs reports/*.json --out reports/capacity-report.md` 生成拐点报告后摘录；ADR-0098）
- 需修复问题：`<Issue 链接或待建；无则写无>`
- 与上次报告对比：`<变化说明>`
- SLO 校准建议：`<是否需要更新 slo-baseline.md 与 ADR-0078；变更需同步文档>`
- 数据与凭据复核：`<确认本报告不含真实地址/账号/口令/Key/连接串>`
