# ADR-0033 · 每 Agent 多窗口共享/用户 Token 配额与单用户覆盖

- 状态：Accepted
- 日期：2026-12-23
- 相关：[数据模型](../architecture/data-model.md)、[API 规格](../api/api.md)、[前端交互](../frontend/ux.md)、[产品概览](../product/overview.md)
- 取代：[ADR-0032](ADR-0032-agent-monthly-token-quota.md)（单字段月限额）

## 背景

ADR-0032 只支持在 `agent_profiles.token_quota_m` 上配置一个 Agent 级的自然月限额，无法按 5 小时/周等更短窗口控制突发用量，也不能区分「全站共享额度」与「每个用户各自额度」，更无法对某个用户单独提额或调整额度。

## 决策

1. **独立配额表 `agent_token_quotas`**：字段 `workspace_id / agent_profile_id / scope / user_id / window_type / limit_m`；`scope=SHARED` 且 `user_id=0` 表示全站共享额度；`scope=USER` 且 `user_id=0` 表示每用户默认额度；`scope=USER` 且 `user_id>0` 表示该用户的覆盖额度；唯一键 `(workspace_id, agent_profile_id, scope, user_id, window_type)`。
2. **三个窗口**：`FIVE_HOUR`（滚动最近 5 小时）、`WEEKLY`（自然周，周一 00:00 起，服务器默认时区）、`MONTHLY`（自然月，1 日 00:00 起）。所有额度单位 M（百万 tokens），`DECIMAL(12,3)`，最多 3 位小数；未配置/0 表示该窗口不限。
3. **同时生效与覆盖语义**：共享额度按 Agent 全站（工作区内所有用户）累计；用户默认额度按每个用户分别累计。存在用户覆盖时，该用户对应窗口使用覆盖值（可提高或降低），未覆盖的窗口回退到用户默认额度；共享、用户两套约束同时生效，任一窗口用量达到限额即拒绝新 Run。
4. **统计与拦截**：通过 `usage_records → runs.agent_profile_id → sessions.user_id` 汇总 `prompt_tokens + completion_tokens`；在新建 Run、重新生成、排队 Run 出队启动前检查，超限抛 `QuotaExceededException` → HTTP 429，提示包含窗口、共享/用户范围、已用与限额 M；已运行中的 Run 允许自然完成。并发请求之间可能短暂超出（软预算，不加锁）。
5. **数据迁移与兼容**：迁移 `V20261223160000__agent_multi_window_token_quotas.sql` 创建新表，把升级时已有的全部 Agent 统一写入 `SHARED/MONTHLY=100.000`（1 亿 tokens 月额度），随后删除旧列 `agent_profiles.token_quota_m`。
6. **API 与界面**：`AgentProfileView/Input` 使用 `quota{sharedFiveHourM,sharedWeeklyM,sharedMonthlyM,userFiveHourM,userWeeklyM,userMonthlyM}`；新增 `GET/PUT/DELETE /api/v1/agent-profiles/{id}/user-quotas[/{userId}]` 管理单用户覆盖；Agent 向导配置 6 个额度，Agent 卡片展示共享/用户默认额度，并提供「用户额度」弹窗按用户设置覆盖（留空继承默认）。

## 后果（正面 / 代价 / 约束）

- 正面：覆盖企业常见的时间窗口与共享/个人/单用户提额场景；配额规则可随 Agent 导出审计；持久化在数据库，重启和多实例一致。
- 代价：每个新 Run 需按窗口查询一次或多次 `usage_records` 汇总；极端并发下可能短暂超出；外部运行底座若未上报 token 用量则无法参与限额统计。
- 约束：5 小时为滚动窗口，周/月为服务器默认时区的自然周期；调整配额只影响后续新 Run，不清零已发生用量；用户覆盖对不存在的用户 ID 不做跨模块校验（由管理端成员列表选择）。

## 备选方案与否决原因

- **在 `agent_profiles` 上继续加 6 个固定字段**：无法支持任意用户的覆盖记录，也无法按用户维护多窗口覆盖 → 独立配额表。
- **只支持共享或只支持用户两种模式二选一**：无法表达「全局总预算 + 每人子预算」同时生效；采用两套 scope 并存、全部约束同时检查。
- **中途超限立即中止运行**：沿用 ADR-0032 的决定，拒绝新 Run、允许进行中的回答完成。
- **全部窗口用内存/Redis 计数器**：存在重启、跨实例和与 `usage_records` 漂移问题 → 直接按时间区间查库汇总。

## 参考

- [ADR-0015 模型路由网关 MVP](ADR-0015-model-routing-gateway-mvp.md)
- [ADR-0032 每 Agent 月 Token 限额（单位 M）](ADR-0032-agent-monthly-token-quota.md)
- `backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/ChatService.java`
