# 专题：0.0.1-rc.4 候选方向总表

> 状态：方向构思 / 讨论稿（2026-12-27）。rc.4 当前已推送 `origin/rc4`（`6b7357f5`）的内容 = 意图与澄清 v2-A/B/C（默认关闭）+ 会话所有者转移与成员自离；以下 R4-7～R4-13 为追加的「大模块」候选，**未拍板、未进 `spec/`、未开 ADR**；R4-1～R4-6 为原意愿识别方向的编号（R4-1/R4-2/R4-6 已收口为 [ADR-0044](../../spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)，R4-3/R4-4/R4-5 未纳入）。
> 2026-12-27 更新：方案 A（R4-7 + R4-8）已开始落地——R4-7 OpenSandbox 可选后端（A2/B2）与 R4-8 多 Agent 工作流编排 v1（固定步骤串行 + 人工审批）已实现（ADR-0045、迁移、测试、管理端页面）。
> 2026-12-28 更新：R4-7 已在真实 OpenSandbox 1.3.1 上验证并修复兼容问题；R4-8 扩展条件分支（ADR-0051）；R4-9 钉钉/飞书、R4-10 组织治理/SCIM、R4-11 知识库企业连接器、R4-12 Agent 评测中心、R4-13 插件草稿生成均已完成首期落地（ADR-0046～0050、迁移、测试与管理端页面）；群聊/主动推送、多租户、出站目录同步、Playwright E2E 等后续项仍留待后续。
> 相关：[rc4-willingness-recognition.md](rc4-willingness-recognition.md)、[agent-runtime-sandbox.md](agent-runtime-sandbox.md)、[knowledge-and-context.md](knowledge-and-context.md)、[agent-run-tracing.md](agent-run-tracing.md)、[rc3-directions.md](rc3-directions.md)、[spec/product/overview.md](../../spec/product/overview.md) §3.3/§4

## 1. 一页结论

- rc.4 目前是「意图与澄清 v2 + 会话所有者转移」的小切口收尾；如果目标是让 rc.4 成为一个有体量的大版本，从下面 6 个大模块里选 1–2 个主推即可，不要全塞。
- **推荐主推：R4-7 OpenSandbox 远程沙箱后端（已有抽象与 PoC，最划算）+ R4-8 多 Agent 工作流编排（产品形态上最大的缺口）**。
- **稳健组合**：R4-7 + R4-9 企业渠道扩展 + R4-12 评测与质量闭环。
- **企业采购向组合**：R4-7 + R4-10 组织与治理 + R4-11 企业数据源连接器。
- **不建议进 rc.4**：R4-3 同意/意愿门增强、硬澄清门与意愿标签、R4-5 行业意愿参考插件、远程插件市场与计费；ClickHouse TraceStore / Playwright E2E 若组合已满可后置。
- 编号延续：R4-1～R4-6 已被意愿识别方向占用，新候选从 R4-7 起。

## 2. rc.4 已有范围（截至 2026-12-27）

| 内容 | 状态 | 依据 |
| --- | --- | --- |
| 意图与澄清 v2-A/B/C（内联 `ask_user_question`、Web 澄清问题卡片、企业微信文本+编号、`intent.fastPath`/`intent.embeddingRoute` 快路提示、`intent.shadow` 影子信号、评测脚本 tool/signal 双模式） | 已落地，默认关闭 | [ADR-0044](../../spec/adr/ADR-0044-intent-clarification-v2-inline-clarify.md)、[overview.md](../../spec/product/overview.md) §3.3 |
| 会话所有者转移与成员自离 | 已落地 | `origin/rc4` 分支既有提交 |
| 版本口径 | 当前版本 `0.0.1-rc.4`（开发中）；最新已发布 Release `0.0.1-rc.3` | [spec/README.md](../../spec/README.md) |

## 3. 候选总表

| 编号 | 方向 | 定位 | 体量 | 风险 | 依赖 | 依据/详细稿 |
| --- | --- | --- | --- | --- | --- | --- |
| R4-7 | OpenSandbox 远程沙箱后端（外部 Agent A2 + Code Interpreter B2） | **推荐主推** | M–L | 中–高（远程沙箱生命周期/网络/凭据） | rc.3 已落 A1 `SandboxBackend` 抽象与 B1 本地 Docker Python 后端；OpenSandbox 测试实例与 ACP 端口桥 PoC 已验证 | [agent-runtime-sandbox.md](agent-runtime-sandbox.md) §4.5/§4.8、[ADR-0036](../../spec/adr/ADR-0036-sandbox-backend-and-code-execution.md) |
| R4-8 | 多 Agent 工作流编排（固定步骤链 + 人工审批节点 + 子 Agent 委派） | **推荐主推（产品缺口最大）** | L | 高（新形态、新状态与权限边界，先开 ADR） | 现有 `ConfirmationGate`、定时/Webhook 触发器、Run 事件流、Trace 与审计 | 尚无稿件，需先出设计稿 |
| R4-9 | 企业渠道扩展（钉钉 / 飞书 + 群聊、主动推送） | 并行候选 | M–L | 中（各家协议差异、群聊权限与限流） | 企微渠道模式（回调验签、互动卡片确认、会话映射、编号问答）、渠道 SDK；主动推送可与 R4-4 合并评估 | 可参照 `backend/plugento-channel-wecom`，无独立稿件 |
| R4-10 | 组织与治理（组织架构/SCIM + 组织级策略模板 + 多租户） | 并行候选（企业采购门槛） | L | 高（权限与隔离贯穿全平台） | 现有工作区成员、通用 ACL 首期、平台设置；R3-7 后半 | [rc3-directions.md](rc3-directions.md) §4（R3-7）、[overview.md](../../spec/product/overview.md) §4 |
| R4-11 | 企业数据源连接器（知识库 connectors：企微文档/飞书/Confluence/SharePoint/OA/ERP） | 并行候选 | M–L | 中（权限映射、增量同步、外部凭据） | 知识库 Phase 3（`http-json` 文档源、外部 `VectorIndex`、OCR、召回评测）；权限映射依赖 R4-10 | [knowledge-and-context.md](knowledge-and-context.md) §6 |
| R4-12 | 评测与质量闭环（Agent/技能评测集、Playwright E2E、压测/SLO、TraceStore 长期存储与采样 UI） | 并行候选（1.0 前必补，工程向） | M–L | 中 | 现有知识库召回评测、`intent-eval` 脚本、k6 smoke 与 SLO 草稿、`TraceStore` 接口 | [testing-and-delivery.md](../../spec/operations/testing-and-delivery.md)、[agent-run-tracing.md](agent-run-tracing.md) |
| R4-13 | 插件生态：实施助手生成插件草稿 → 校验 → 走现有安装/确认/审计（R3-7 前半；远程市场/计费单列后置） | 更远/小候选 | M | 中（生成代码的安全边界） | 现有插件 manifest、zip 校验、信任等级、多语言 SDK | [rc3-directions.md](rc3-directions.md) §4（R3-7） |

## 4. 候选摘要

### R4-7 OpenSandbox 远程沙箱后端（A2 + B2）

- **现状**：rc.3 已落 A1（`SandboxBackend`/`SandboxSession`/`SandboxProcess` 抽象，LOCAL/DOCKER 搬迁）与 B1（`plugento-code-sandbox` + `python_run` + 本地 Docker Python 执行后端，`features.code-sandbox` 默认关闭）；已拍板「轻量默认 DOCKER + OpenSandbox 可选后端」。OpenSandbox 测试实例（1.3.1，Docker runtime）已验证基础建箱、Code Interpreter 与 ACP 端口桥（`pi-acp` 底座跑通 `initialize`/`session/new`/`session/prompt`）。
- **首版切片**：A2 `OpenSandboxBackend` 跑通真实 `claude-code` / `pi` 底座的 ACP 一轮对话、取消/超时与断线清理；B2 复用同一 OpenSandbox 服务跑 Code Interpreter（按 Run 隔离 kernel，Run 结束回收，产物回传登记为 `ArtifactRef`）。
- **待定/风险**：官方 Java SDK（`com.alibaba.opensandbox:sandbox`）还是手写最小 REST + SSE/WebSocket 客户端；每会话持久沙箱 vs 每 Run 生命周期、TTL 与孤儿对账；凭据用 Credential Vault 还是进程 env + 出站 `networkPolicy`；与公司 1.2.0 的兼容下限；默认仍 DOCKER，不改变部署前提。

### R4-8 多 Agent 工作流编排

- **现状**：`AgentProfile` 只是配置（提示词、技能、可用插件范围、知识库绑定），会话绑定单个 Agent；`@Agent` 只是让人类聊天唤起 Agent，代码中没有 workflow / subagent / DAG / handoff 概念。知识库方向稿也把「工作流编排」列为后续方向。
- **首版切片建议**：固定步骤串行模板（步骤 = 调用某 Agent / 工具 / 人工确认节点），执行仍落成普通 Run 并由 `session_events` 恢复；人工节点复用 `ConfirmationGate` 与现有确认卡；入口复用触发器（定时/Webhook/企微）。子 Agent 委派、条件分支、DAG 放后续。
- **待定/风险**：新形态要先开 ADR 定边界；是否引入新表/新 Run 状态；步骤级配额与 Token 计费、发起人身份与权限贯穿；失败重试与人工中断；前端时间线如何展示步骤。

### R4-9 企业渠道扩展（钉钉 / 飞书 + 群聊、主动推送）

- **现状**：渠道只有 Web（`WebChannelAdapter`）与企业微信（`plugento-channel-wecom`：回调验签解密、去重、会话映射、互动卡片确认、文本「同意/拒绝」、澄清文本 + 编号回复映射）；渠道 SDK 已有；钉钉/飞书在 spec §4 明确列为后续。
- **首版切片**：先在钉钉、飞书中选 1 家做单聊机器人（文本指令、确认卡/文本确认、澄清编号问答），复用企微的会话映射与回调模式；群聊 @机器人 与主动推送（定时汇报、异常提醒）后置，主动触发与 R4-4 合并评估。
- **待定/风险**：各平台卡片/回调协议差异与验签、消息去重与限流、凭据加密保存、群聊里多用户共享会话的权限归属（与 R3-1 委托身份衔接）。

### R4-10 组织与治理（组织架构/SCIM + 组织级策略模板 + 多租户）

- **现状**：只有工作区 `ADMIN`/`MEMBER`、成员目录、`acl_entries` 通用 ACL（首期仅接入 Agent 使用权限）、平台设置与 Agent/用户 Token 配额；没有组织架构/部门/SCIM 同步、没有组织级策略模板（插件白名单、确认严格度、模型与知识保留）、没有多租户隔离与计费。
- **首版切片建议**：先做组织级策略模板（基于现有平台设置与策略槽位，按工作区/组织生效），再做组织架构只读同步（复用已有 OIDC/企微身份映射到部门，用于成员目录与 ACL 主体），多租户按工作区隔离审计先行。
- **待定/风险**：权限模型先收敛再实现（避免角色量表、ACL、策略模板三套并存）；组织同步涉及外部 IdP 字段映射；跨租户隔离前后端查询条件与审计范围要一次定清。

### R4-11 企业数据源连接器（知识库 connectors）

- **现状**：知识库 Phase 3 已有 `knowledge_sources`（`connector_type=http-json`，GET 配置的 URL 同步）、8 种文件格式解析、结构化分块、查询改写/Rerank、外部 `VectorIndex`、OCR 与召回评测；但企业内容来源仍主要靠人工上传或 http-json。
- **首版切片建议**：在企微文档/飞书文档/Confluence 中选 1–2 家做只读增量同步（按外部文档 id + 校验和幂等替换，沿用 rc.3 去重口径），权限映射尽量复用已有身份与 R4-10 组织映射。
- **待定/风险**：外部文档权限如何映射到知识库可见范围；增量同步失败重试与删除同步；凭据托管；解析差异（表格/图片）。

### R4-12 评测与质量闭环（工程向）

- **现状**：已有知识库召回评测（API + 管理端页面）、`scripts/intent-eval/`（tool / signal 双模式 + 自检）、`scripts/loadtest/k6-chat-flow.js` 与 `slo-baseline.md` 草稿；缺 Agent/技能级评测集与回归、Playwright E2E、正式压测基线与 SLO 拍板、ClickHouse TraceStore（`TraceStore` 接口已预留）、管理端采样设置与多层 span 树。全量前端测试在本地并行负载下有一个既有偶发超时用例（`App.test.tsx` 的退出共享会话，2026-12-27 记录，与 rc.4 改动无关），纳入质量闭环一并修。
- **首版切片**：固定 Agent 评测集与回归（`ScriptedModelProvider` 离线 + 可选真模型），3–5 条关键路径 Playwright smoke，一轮 k6 基线并拍 SLO v0；TraceStore 长期存储（ClickHouse/对象存储）后置。
- **待定/风险**：评测标准由谁定（离线脚本 vs 真实模型成本）；Playwright 在 CI 里跑前端需要前端构建与后端测试库；压测数据与凭据不入库。

### R4-13 插件生态：实施助手生成插件草稿

- **现状**：插件 manifest 校验、zip ≤20MB 与防路径逃逸、`.versions` 归档回滚、配置加密与 `PLUGENTO_CONFIG_<key>` 注入、信任等级与确认策略、Java/Python/TS SDK、`@plugento/plugin-ui` 都已有；R3-7 提到的「实施助手生成插件草稿 → 校验 → 走现有安装/确认/审计（不热改内核）」未做；远程插件市场/计费已明确后置。
- **首版切片**：受控模板生成 MCP 工具插件草稿，走现有 manifest 校验、人工确认、zip 安装与审计；不自动热改宿主。
- **待定/风险**：生成代码的安全边界与提示注入；插件模板与 SDK 版本同步；是否允许生成自定义槽位实现。

## 5. 不建议纳入 rc.4

- **R4-3 同意/意愿门增强、硬澄清门与意愿标签分类**：与现有 `ConfirmationGate`、`ask_user_question` 重叠，收益偏窄。
- **R4-4 主动意愿信号与触发（独立版）**：可与 R4-9 的主动推送合并评估，不单独立项。
- **R4-5 行业意愿参考插件**：太垂直，不适合当 rc.4 主线。
- **远程插件市场 / 计费**：依赖插件签名、信任等级与权限模型，比 R4-13 重得多，先做 R4-13。
- **管理端意图评测页（Phase C）**：已有离线 `intent-eval` 脚本，等真模型评测结果再评估。
- **ClickHouse TraceStore / Playwright E2E 全量**：若组合已排满，可从 R4-12 拆出后置。

## 6. 建议的 rc.4 组合与待拍板问题

**建议组合**：

- **方案 A（体量优先，推荐）**：R4-7 OpenSandbox 收口 + R4-8 多 Agent 工作流编排——前者把 rc.3 留下的沙箱底座收口，后者让平台从「单 Agent 对话」跨到「可编排的流程」。
- **方案 B（稳健）**：R4-7 + R4-9 企业渠道扩展 + R4-12 评测与质量闭环。
- **方案 C（企业采购向）**：R4-7 + R4-10 组织与治理 + R4-11 企业数据源连接器。
- 若 rc.4 准备尽快发布，则维持现有范围不动，R4-7～R4-13 转入 rc.5 讨论。

| # | 问题 | 出处 | 建议默认 |
| --- | --- | --- | --- |
| 1 | rc.4 是否继续扩范围，还是维持意图与澄清 v2 + 所有者转移封版？ | 本文 §1/§6 | 未定；扩范围则只选 1–2 个大模块 |
| 2 | 主推哪个组合？ | 本文 §6 | 方案 A（R4-7 + R4-8） |
| 3 | R4-8 第一版形态：固定步骤串行 + 人工审批，还是直接 DAG？ | R4-8 | 固定步骤串行；子 Agent 委派与分支放后续 |
| 4 | R4-7 接入方式：官方 Java SDK 还是最小 REST + SSE/WS 客户端？默认后端？ | R4-7 / agent-runtime-sandbox §4.5/§4.7 | 先用 PoC 对比 SDK 与手写客户端；默认仍 DOCKER |
| 5 | R4-9 首批接钉钉还是飞书？先单聊还是群聊？ | R4-9 | 先 1 家单聊机器人；群聊与主动推送后置 |
| 6 | R4-10 先做组织级策略模板还是组织架构/SCIM？ | R4-10 | 先策略模板（复用平台设置与策略槽位） |
| 7 | R4-11 首批连接器选哪家？ | R4-11 | 企微文档或飞书文档（与 R4-9 同生态） |
| 8 | R4-12 是否随 rc.4 做，做到什么程度？ | R4-12 | 至少 Playwright smoke + k6 基线；ClickHouse 后置 |

## 7. 共性风险

- **单实例内存态继续扩散**：会话实时、会话锁、企微澄清待选项（`pendingClarifyOptions`）、Run 事件缓冲均为 JVM 内存态；多实例需统一换 Redis 或共享存储，新增渠道/工作流前要写清楚前提。
- **委托身份与权限贯穿面**：R4-8 步骤/子 Agent、R4-9 群聊、R4-10 组织策略、R4-11 连接器都触达发起人身份、个人记忆、配额、确认与审计，需沿用 rc.3 委托身份口径逐一核对。
- **外部系统接入的安全边界**：OpenSandbox、钉钉/飞书、企业数据源都涉及出站网络、凭据加密（`SecretBox`）、SSRF 与审计，实现前先写 ADR 的威胁模型；公开仓库红线不变。
- **新能力没有客观验收**：工作流/渠道/连接器的质量依赖评测与压测，R4-12 若不做，新模块容易只靠手工冒烟。
- **规格同步**：拍板后按 [AGENTS.md](../../AGENTS.md) 先落 `spec/`/ADR 再写代码与测试；当前所有候选只在 `.agent/topics/`，未改 `spec/`、未开 ADR、未提交。

## 8. 未验证点

- 未核对公司内部对钉钉/飞书、组织架构/SCIM 同步的实际优先级与现网 IdP 字段。
- R4-8 体量为经验估计，尚无设计稿；工作流是否复用 `runs` 状态机或独立表未评估。
- R4-7 未测 Java SDK、execd `/pty` raw 模式、`commands` SSE 取消/超时、真实 `claude-code` / `codex` 底座与真实模型网关、Credential Vault、与 OpenSandbox 1.2.0 的兼容性、每会话持久沙箱跨 Run 复用与 TTL 对账。
- R4-10/R4-11 未核对现有 OIDC/企微身份字段与成员目录是否可直接映射到部门/外部文档权限。
- R4-12 未核对全量前端测试中 `App.test.tsx` 退出共享会话用例在 CI 上是否稳定复现（本地并行负载下偶发超时，单独运行通过）。

---

*本文为方向总表讨论稿，未改动任何代码与 `spec/`；拍板范围后按主线先落 `spec/`/ADR，再拆分实现任务。*
