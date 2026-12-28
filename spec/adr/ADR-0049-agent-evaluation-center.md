# ADR-0049 · Agent 评测中心（评测集 + 用例回归 + 通过率统计）

- 状态：Accepted（2026-12-28 落地，目标版本 `0.0.1-rc.4`，默认关闭）
- 日期：2026-12-28
- 相关：[product/overview.md](../product/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)

## 背景

rc.4 前只有知识库召回评测与 `scripts/intent-eval`，缺少 Agent 级质量回归闭环（R4-12）。首期做一个可运营的 Agent 评测集：固定用例、真实发起 Run、按包含/精确/正则判定并统计通过率与平均耗时；TraceStore 替换与全量 Playwright 留后续。

## 决策

1. 新增可选模块 `plugento-eval`（仅依赖 `common`、`kernel-api`），`PlatformModule` 能力 `eval`、`featureKey=features.eval`（默认关闭），管理端「运行中心 → 评测中心」页。
2. 4 张表：`eval_datasets`（绑定一个 Agent）、`eval_cases`（input/expected/matchMode=CONTAINS/EXACT/REGEX）、`eval_runs`、`eval_results`。
3. `EvalService.startRun` 创建 PENDING 运行并异步逐用例执行：创建临时会话并以触发者身份发起普通 Run，轮询至终态（单用例 120 秒超时自动取消），取最后一条 ASSISTANT 消息按匹配方式判定，完成后删除临时会话；结果写 `eval_results` 并回填通过数与平均耗时。支持 `CONTAINS`（忽略大小写）、`EXACT`（去首尾空白）、`REGEX`（DOTALL）。
4. 管理接口 `/api/v1/admin/eval/**` 仅 ADMIN、全部写接口带 `@AuditAction` 与 `AuditChanges`。

## 后果

- 正面：Agent 改动可用固定用例回归，自动清理评测会话；不引入外部依赖，STUB/真实模型均可运行。
- 代价：评测在进程内虚拟线程异步执行，服务重启会丢失 RUNNING 运行；工具确认型用例在无人确认时会在 120 秒超时失败；尚无离线确定性评测集/Playwright 集成。

## 参考

- 实现：`backend/plugento-eval/`、`backend/plugento-web/.../EvalController.java`、`frontend/apps/admin/src/features/eval/`
- 测试：`EvalServiceTest`、`EvalIntegrationTest`
