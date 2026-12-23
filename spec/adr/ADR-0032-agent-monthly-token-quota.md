# ADR-0032 · 每 Agent 月 Token 限额（单位 M）

- 状态：Superseded by ADR-0033
- 日期：2026-12-23
- 相关：[数据模型](../architecture/data-model.md)、[API 规格](../api/api.md)、[前端交互](../frontend/ux.md)、[产品概览](../product/overview.md)

## 背景

平台已经有按工作区汇总的 `usage_records`（每次模型调用的 prompt / completion tokens），但 Agent 配置没有额度概念，无法限制单个 Agent 每月消耗的 Token 预算；管理员只能事后在「用量统计」查看。

## 决策

1. **字段与单位**：`agent_profiles.token_quota_m DECIMAL(12,3) NULL`，单位为 M（百万 tokens，例如 5 表示 5,000,000 tokens）；`NULL` 表示不限，最多 3 位小数，上限 `999999999.999`；PATCH 不传保持原值，传 `0` 清除限额。
2. **统计口径**：自然月（服务器默认时区每月 1 日 0 点重置），按该 Agent 的 `usage_records` 中 `prompt_tokens + completion_tokens` 之和统计；通过 `run_id → runs.agent_profile_id` 关联工作区与 Agent，旧月份记录不计入。
3. **拦截点**：在创建新 Run（`startRun`）、重新生成（`regenerateLast`）以及排队 Run 出队启动前检查；当月已用 ≥ 限额时抛出 `QuotaExceededException`，Web 层返回 HTTP 429，错误信息包含 Agent 名、已用 M 与限额 M。已在运行的 Run 允许自然结束，不中途打断。
4. **管理端配置**：Agent 三步向导的「基本信息」增加「每月 Token 限额（M）」输入框，Agent 卡片展示 `X M / 月` 或「不限」，确认页摘要同步显示。
5. **计量边界**：仅统计模型网关成功上报 token 的调用；外部运行底座（Docker/ACP）若未上报 token 则无法计量；并发请求之间可能短暂超出限额（软月度预算，不引入额外计数器锁）。

## 后果（正面 / 代价 / 约束）

- 正面：配置简单直观，单位 M 与管理员预算口径一致；持久化在 Agent 配置中，重启与多实例下生效；复用现有 `usage_records`，无需新增用量表或迁移历史数据。
- 代价：极端并发下同一时刻的多个 Run 可能都通过启动前检查，产生少量超额；需要外部运行底座上报 token 后才能对其生效。
- 约束：限额按服务器默认时区的自然月计算；调整限额只影响后续新 Run，不会中断已开始的 Run。

## 备选方案与否决原因

- **中途超限立即中止运行**：用户确认选择「拒绝新 Run」，允许进行中的回答完成，避免回答被截断。
- **单独的内存计数器/Redis 计数器**：需要处理重启恢复、跨实例同步与过期重置，且与 `usage_records` 真源可能漂移 → 直接查库汇总。
- **只统计 completion tokens**：与模型账单口径不一致，prompt 往往占主要消耗 → 统计 prompt + completion 总量。

## 参考

- [ADR-0015 模型路由网关 MVP](ADR-0015-model-routing-gateway-mvp.md)
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`
