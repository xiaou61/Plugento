# ADR 索引（架构决策记录）

> 规则：任何影响架构、数据模型、接口契约、安全边界、UI 体系、部署/交付方式的取舍，都要在 `spec/adr/` 新增 ADR 并更新本索引。已被取代的 ADR 不改正文中的决策，改为追加“被 ADR-XXXX 取代”的状态说明。

| 编号 | 标题 | 状态 | 日期 |
| --- | --- | --- | --- |
| [ADR-0001](ADR-0001-microkernel-slots-and-sdks.md) | 微内核 + 14 槽位 + 多语言 SDK | Accepted | 2026-12-18 |
| [ADR-0002](ADR-0002-multi-agent-and-marketplace.md) | 多 Agent、技能组合与市场 | Accepted（槽位页交互见 ADR-0018） | 2026-12-19 |
| [ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md) | 简约白蓝企业 UI 与自维护组件库（取代玻璃主题） | Accepted | 2026-12-19 |
| [ADR-0004](ADR-0004-pagination-and-audit-center.md) | 统一分页与管理员操作审计中心 | Accepted | 2026-12-19 |
| [ADR-0005](ADR-0005-agent-run-tracing-mvp.md) | Agent 运行追踪 MVP（MySQL + Redis Streams + OTLP） | Accepted | 2026-12-19 |
| [ADR-0006](ADR-0006-otlp-protobuf-grpc-sampling-trace-ui.md) | OTLP Protobuf/gRPC、采样与 Trace 详情 UI | Accepted | 2026-12-19 |
| [ADR-0007](ADR-0007-jwt-jti.md) | JWT 增加随机 jti | Superseded by ADR-0017 | 2026-12-19 |
| [ADR-0008](ADR-0008-extension-config-env-injection.md) | 扩展配置加密存储与环境变量注入 | Accepted | 2026-12-19 |
| [ADR-0009](ADR-0009-spec-meta-repo.md) | 建立 `spec/` 元仓库作为设计真源并强制同步 | Accepted | 2026-12-19 |
| [ADR-0010](ADR-0010-external-agents-runtime-and-sandbox.md) | 外部 Agent 独立成可选模块（连接器 + 沙箱，不使用槽位） | Accepted | 2026-12-19 |
| [ADR-0011](ADR-0011-agent-execution-port-and-module-registry.md) | 泛化 Agent 执行端口与模块注册表/能力清单 | Accepted | 2026-12-19 |
| [ADR-0012](ADR-0012-agent-runtime-base-docker-sandbox.md) | Agent 通过 runtime_kind 选择运行底座（外部底座走 Docker 云端沙箱） | Accepted | 2026-12-19 |
| [ADR-0013](ADR-0013-model-picker-and-agent-runtime-image.md) | 管理端模型列表弹窗选择 + 内置外部底座统一镜像 | Accepted | 2026-12-19 |
| [ADR-0014](ADR-0014-model-config-context-window-and-routing-plugin.md) | 模型配置仅加上下文窗口，高级模型路由作为插件 | Accepted | 2026-12-19 |
| [ADR-0015](ADR-0015-model-routing-gateway-mvp.md) | 模型路由网关 MVP（Go + SQLite + 实时流转图） | Accepted | 2026-12-19 |
| [ADR-0016](ADR-0016-embedded-gateway-admin-via-backend-proxy.md) | 网关管理页无感嵌入 Plugento 管理端（JWT + 后端代理注入内部 Token） | Accepted | 2026-12-19 |
| [ADR-0017](ADR-0017-opaque-session-cookie-auth.md) | 服务端不透明会话 + HttpOnly Cookie 认证（取代 JWT localStorage） | Accepted | 2026-12-19 |
| [ADR-0018](ADR-0018-slot-binding-page-scope-groups.md) | 槽位绑定页按作用域分组并移除拖拽（修订 ADR-0002 槽位交互） | Accepted | 2026-12-21 |
| [ADR-0019](ADR-0019-plugin-page-tool-plugins-only.md) | 插件管理页只展示工具插件并卡片化 | Accepted | 2026-12-21 |
| [ADR-0020](ADR-0020-mcp-gateway-plugin-contract.md) | MCP 网关接入下的插件契约（插件 = 能力接入包） | Accepted | 2026-12-21 |
| [ADR-0021](ADR-0021-mcp-gateway-redis-shared-state.md) | MCP 网关多实例共享状态采用可选 Redis 模式 | Accepted | 2026-12-21 |
| [ADR-0022](ADR-0022-dual-vitepress-docs-sites.md) | 双 VitePress 文档站（技术架构直出 spec + 业务使用手册） | Accepted | 2026-12-22 |
| [ADR-0023](ADR-0023-platform-runtime-settings.md) | 平台运行设置（管理台可配开关与参数） | Accepted | 2026-12-22 |
| [ADR-0024](ADR-0024-enterprise-sso-and-wecom-channel.md) | 企业身份联合与企业微信双向渠道 | Accepted | 2026-12-22 |
| [ADR-0025](ADR-0025-knowledge-base-and-memory.md) | 知识库、引用溯源与长期记忆 | Accepted | 2026-12-22 |
| [ADR-0026](ADR-0026-context-budget-and-module-tools.md) | 统一上下文预算与模块内置工具 | Accepted | 2026-12-22 |
| [ADR-0027](ADR-0027-frontend-modular-architecture.md) | 前端模块化架构（路由壳 + feature 切片 + app-kit） | Accepted | 2026-12-22 |
| [ADR-0028](ADR-0028-external-agent-acp-session-resume.md) | 外部 Agent ACP 会话恢复与多轮记忆 | Accepted | 2026-12-22 |
| [ADR-0029](ADR-0029-agent-output-markdown-rendering.md) | Agent 输出 Markdown 渲染（@ant-design/x-markdown） | Accepted | 2026-12-22 |
| [ADR-0030](ADR-0030-session-journal-and-context-lifecycle.md) | 会话事件流（journal）、单会话串行排队与上下文生命周期 | Accepted | 2026-12-22 |
| [ADR-0031](ADR-0031-plugin-runtime-isolation-and-workspace-slots.md) | 插件运行隔离可配置与槽位绑定按工作区生效 | Accepted | 2026-12-23 |
| [ADR-0032](ADR-0032-agent-monthly-token-quota.md) | 每 Agent 月 Token 限额（单位 M） | Superseded by ADR-0033 | 2026-12-23 |
| [ADR-0033](ADR-0033-multi-window-shared-user-token-quotas.md) | 每 Agent 多窗口共享/用户 Token 配额与单用户覆盖 | Accepted | 2026-12-23 |
| [ADR-0034](ADR-0034-team-collaboration-sessions.md) | 团队协作会话（角色共享、委托身份与 Chat mode） | Accepted | 2026-12-24 |
| [ADR-0035](ADR-0035-progressive-tool-and-doc-disclosure.md) | 工具与文档渐进披露（命名空间发现 + 按需描述） | Accepted | 2026-12-24 |
| [ADR-0036](ADR-0036-sandbox-backend-and-code-execution.md) | 沙箱后端可插拔与代码执行可选模块（A1/B1） | Accepted | 2026-12-24 |
| [ADR-0037](ADR-0037-session-collaboration-enhancements.md) | 会话协作增强：站内通知、消息编辑/撤回、公开分享、跨工作区与通用 ACL | Accepted | 2026-12-24 |
| [ADR-0038](ADR-0038-cluster-session-broadcast-and-lock.md) | 多实例会话广播（Redis Pub/Sub）与分布式会话锁 | Accepted | 2026-12-24 |
| [ADR-0039](ADR-0039-interactive-sandbox-html-widget.md) | 交互式沙箱 HTML 产物（版本化 html_widget） | Accepted | 2026-12-24 |
| [ADR-0040](ADR-0040-knowledge-phase3.md) | 知识库 Phase 3：查询改写/Rerank、外部 VectorIndex、OCR、文档源与召回评测 | Accepted | 2026-12-24 |
| [ADR-0041](ADR-0041-frontend-extension-points-2.md) | 前端扩展点 2.0（受控插槽注册表） | Accepted | 2026-12-24 |
| [ADR-0042](ADR-0042-mcp-gateway-openapi-source.md) | MCP 网关 OpenAPI 源（第三类 Server 源） | Accepted | 2026-12-24 |
| [ADR-0043](ADR-0043-intent-signal-and-clarification.md) | 意图与澄清信号层（v1 前置分类设计，已被 ADR-0044 取代） | Superseded by ADR-0044 | 2026-12-25 |
| [ADR-0044](ADR-0044-intent-clarification-v2-inline-clarify.md) | 意图与澄清 v2：主模型内联澄清工具 `ask_user_question` + 可选影子信号（v2-A 已落地） | Accepted | 2026-12-26 |
| [ADR-0045](ADR-0045-multi-agent-workflow-orchestration.md) | 多 Agent 工作流编排（固定步骤串行：Agent 步骤 + 人工审批节点，v1 已落地） | Accepted | 2026-12-27 |
| [ADR-0046](ADR-0046-enterprise-im-channels.md) | 企业 IM 渠道扩展：钉钉与飞书机器人（文本确认 + 澄清编号问答） | Accepted | 2026-12-28 |
| [ADR-0047](ADR-0047-org-governance-scim-and-policy-templates.md) | 组织治理：组织单元、SCIM 2.0 入站目录同步与组织级策略模板 | Accepted | 2026-12-28 |
| [ADR-0048](ADR-0048-knowledge-enterprise-connectors.md) | 知识库企业数据源连接器扩展（Confluence / 飞书云文档 + 凭据加密） | Accepted | 2026-12-28 |
| [ADR-0049](ADR-0049-agent-evaluation-center.md) | Agent 评测中心（评测集 + 用例回归 + 通过率统计） | Accepted | 2026-12-28 |
| [ADR-0050](ADR-0050-plugin-draft-generation.md) | 插件草稿生成（受控模板 → zip 校验 → 现有安装链路） | Accepted | 2026-12-28 |
| [ADR-0051](ADR-0051-workflow-conditional-branches.md) | 工作流条件分支扩展（条件步骤 + 向后跳转 + 跳过标记） | Accepted | 2026-12-28 |
| [ADR-0052](ADR-0052-workbench-warm-paper-ui.md) | 工作台视觉改版：暖白纸感 + 墨色极简（Claude / OpenDesign 风格，默认配色已被 ADR-0053 取代） | Superseded by ADR-0053 | 2026-12-28 |
| [ADR-0053](ADR-0053-workbench-white-blue-and-theme-customization.md) | 工作台默认回归白蓝企业风 + 主题定制（白蓝/暖白预设、自定义强调色） | Accepted | 2026-12-28 |
| [ADR-0054](ADR-0054-session-branch-collaboration.md) | 会话分支协作（主线 + 分支 + 采纳到主线；fork 升级为创建分支） | Accepted | 2026-12-28 |
| [ADR-0055](ADR-0055-session-branch-complete-mechanism.md) | 会话分支协作完整机制（成员继承、工作流自动分支、cherry-pick/产物合并、分支配额） | Accepted | 2026-12-28 |
| [ADR-0056](ADR-0056-animated-agent-avatar-bloub.md) | Agent 动效头像（Bloub WebGL 2，全展示位、共享上下文、子路径懒加载 + 静态降级） | Accepted | 2026-12-28（2026-12-29 修订） |
| [ADR-0057](ADR-0057-command-palette-and-sortable-list.md) | 命令面板与拖拽排序组件（cmdk + dnd-kit 封装进 `@plugento/ui`，不引入其余清单库） | Accepted | 2026-12-28 |
| [ADR-0058](ADR-0058-observability-module-and-realtime-dashboard.md) | 可观测性拆分为可选模块与实时监控大盘 | Accepted | 2026-12-28 |
| [ADR-0059](ADR-0059-fluent2-workbench-and-carbon-admin-patterns.md) | 大厂设计规范落地：工作台 Fluent 2 模式 + 管理端 Carbon 表格模式（IBM Plex 字体、命令栏收纳、空态提示、批量操作条） | Accepted | 2026-12-28 |
| [ADR-0060](ADR-0060-prompt-template-library.md) | 提示词模板库（独立菜单、版本化、变量与片段引用） | Accepted | 2026-12-29 |
| [ADR-0061](ADR-0061-knowledge-v2.md) | 知识库 v2：证据判断 / 多跳检索、父段上下文、连接器与定时同步、运营闭环与访问令牌（含 MCP 端点、KB ACL、多 Embedding Profile） | Accepted | 2026-12-29 |
| [ADR-0062](ADR-0062-knowledge-bound-to-agent.md) | 知识库跟随 Agent 绑定，工作台不设独立「问知识库」入口（会话头部展示绑定知识库） | Accepted | 2026-12-29 |
| [ADR-0063](ADR-0063-multi-database-and-rc-migration-archive.md) | 多数据库方言支持（MySQL 系 / PG 系分档，MyBatis databaseId）与按 RC 归档迁移（全量基线 + 活跃增量） | Accepted | 2026-12-29 |
| [ADR-0064](ADR-0064-knowledge-organization-p0.md) | 知识组织层 P0：上下文索引文本、标签过滤、分块编辑修订、摘要目录与 MCP 工具面（含令牌工具范围与限流） | Accepted | 2026-12-29 |
| [ADR-0065](ADR-0065-knowledge-wiki-and-document-acl.md) | 知识库 Wiki 知识编译（互链页面、来源锚点、编辑修订回滚）与文档级 ACL 检索过滤 | Accepted | 2026-12-29 |
| [ADR-0066](ADR-0066-ops-readiness.md) | 运维就绪：启动配置校验（PLUGENTO_SECRET_KEY fail-fast）、liveness/readiness 探针与优雅停机 | Accepted | 2026-12-29 |
| [ADR-0067](ADR-0067-contract-freeze-and-deprecation-policy.md) | 0.0.1 对外契约冻结与弃用政策（兼容/破坏性变更判定、弃用窗口、版本与发布检查表） | Accepted | 2026-12-29 |
| [ADR-0068](ADR-0068-personal-access-tokens.md) | 个人访问令牌（PAT）：`pat_` 前缀、哈希存储、read/write scope、有效期与吊销，开放平台 API 调用凭证 | Accepted | 2026-12-29 |
| [ADR-0069](ADR-0069-acl-org-subject-and-query.md) | 通用 ACL 扩展：组织单元主体（ORG，上级继承/单元删除清理）与管理端统一查询/判定接口 | Accepted | 2026-12-30 |
| [ADR-0070](ADR-0070-outbound-webhooks.md) | 出站 Webhook：Run 终态事件订阅、HMAC-SHA256 签名投递、退避重试与投递记录、SSRF 校验 | Accepted | 2026-12-30 |
| [ADR-0071](ADR-0071-audit-log-export.md) | 审计日志合规导出：按时间/操作者/资源筛选，XLSX（默认）/CSV/JSON，脱敏不变并留痕 | Accepted | 2026-12-30 |
| [ADR-0072](ADR-0072-deployment-topology-single-instance.md) | 0.0.1 部署拓扑：单后端实例承诺、容量边界与启动拓扑提示（`PLUGENTO_CLUSTER_REDIS_URL` 仅部分能力） | Accepted | 2026-12-30 |
| [ADR-0073](ADR-0073-unified-utils.md) | 统一工具类 `Utils`：合并 common 原 6 个工具类，收口 truncate/日期格式化/CSV 转义/HMAC 等重复实现 | Accepted | 2026-12-30 |
| [ADR-0074](ADR-0074-hitl-workflow-approval.md) | HITL 审批节点增强：指定审批人、或签/会签、审批意见、转交、超时自动拒绝与成员待审批接口 | Accepted | 2026-12-30 |
| [ADR-0075](ADR-0075-workflow-step-retry-timeout.md) | 工作流 2.0 第一步：Agent 步骤级超时 `timeoutSeconds` 与失败重试 `maxRetries`（子运行失败/超时按次重试） | Accepted | 2026-12-30 |
| [ADR-0076](ADR-0076-official-site-and-seo-geo.md) | 官网落地页（`docs/landing`）与 SEO / GEO 基线；站点路径调整为 `/` 官网、`/docs/` 架构、`/manual/` 手册、`/demo/` 演示（修订 ADR-0022 路径布局；落地页实现由 ADR-0079 修订） | Accepted | 2026-12-30 |
| [ADR-0077](ADR-0077-workflow-versions-and-dry-run.md) | 工作流 2.0：定义版本历史/回滚（追加式快照）与试运行 dry-run（只读渲染提示词与配置说明） | Accepted | 2026-12-30 |
| [ADR-0078](ADR-0078-slo-v1-and-prerelease-e2e.md) | 压测 SLO v1（可用性/延迟/端到端/容量基线）与发版前 E2E 固定流程（API smoke/Playwright/清理与记录） | Accepted | 2026-12-30 |
| [ADR-0079](ADR-0079-official-site-custom-vite-three.md) | 官网改用自定义 Vite + Three.js 单页站（3D 光核 Hero、动效与可交互演示；替代 VitePress 落地页，SEO / GEO 基线与发布路径沿用 ADR-0076；视觉与实现由 ADR-0080 修订） | Accepted | 2026-12-30 |
| [ADR-0080](ADR-0080-official-site-white-blue-redesign.md) | 官网白蓝改版：磁吸微内核（DOM/SVG/CSS 3D，移除 Three.js）+ 滚动驱动的界面剧场 + 6 张会动的 Bento 小机关（交互与版式由 ADR-0083 修订） | Accepted | 2026-12-30 |
| [ADR-0081](ADR-0081-proactive-push-scheduled-tasks.md) | 主动推送：定时任务结果推送到企业微信/钉钉/飞书渠道（`pushText` 端口）+ 投递记录与失败重试 | Accepted | 2026-12-30 |
| [ADR-0082](ADR-0082-app-package-export-import.md) | 应用包导出/导入：Agent + 提示词模板 + 仅引用该 Agent 的工作流打包为可移植 JSON 并导入重建 | Accepted | 2026-12-30 |
| [ADR-0083](ADR-0083-official-site-interactive-upgrade.md) | 官网交互升级：自动播放电影式界面剧场（聚光镜头 + 四套剧本）、插槽实验台（货架换装实时预览）、能玩的 Bento 机关与 Hero 连线电流（交互与版式由 ADR-0088 修订） | Accepted | 2026-12-30 |
| [ADR-0084](ADR-0084-workflow-parallel-subflow-and-canvas.md) | 工作流 2.0：并行步骤、子流程步骤与可视化画布 / 运行回放 | Accepted | 2026-12-31 |
| [ADR-0085](ADR-0085-open-platform-oauth-embed-and-signing.md) | 开放平台：OAuth2 应用、应用级 API Key、网页嵌入与应用包签名 | Accepted | 2026-12-30 |
| [ADR-0086](ADR-0086-group-chat-email-cards-and-approval-push.md) | 群聊机器人（企微/钉钉/飞书 @机器人 → 群会话归属/去重/限流）、邮件推送通道、统一消息卡片、审批推送/渠道内回调/超时升级与成员端「我的待审批」页 | Accepted | 2026-12-30 |
| [ADR-0087](ADR-0087-postgres-dialect-and-database-support-matrix.md) | 多数据库支持：`PLUGENTO_DB_DIALECT` 方言开关、PostgreSQL 等价迁移链与 MyBatis `databaseId` 分叉、CI PostgreSQL job 与信创支持矩阵（未在真实信创库烟测） | Accepted | 2026-12-30 |
| [ADR-0088](ADR-0088-official-site-cinema-scroll.md) | 官网二轮改版：钉住视口的 3D 滚动电影剧场（相机关键帧 + 四套剧本 + 自动播放按钮）、14 槽位横向滚动卡片走廊、Bento 进场自动演示与 3D 倾斜、大幅文案减法 | Accepted | 2026-12-30 |
| [ADR-0089](ADR-0089-run-anomaly-insight.md) | 运行异常巡检（规则版）：`run_anomalies` 表、`RunInspectApi` 只读端口、FALSE_SUCCESS / MISSING_ENTITY_ARG / COST_DRIFT 规则、定时与手动扫描、运行详情异常 Tab / 列表徽标 / 仅看异常、异常→评测用例与大盘 `byAgent` 分组 | Accepted | 2026-12-31 |
| [ADR-0090](ADR-0090-tool-governance-meta-tool.md) | 工具治理补齐：T1 可修正报错与参数顶层校验（含网关超时文案）、T2 tool_search 拆词检索与插件 `mcp.toolAliases` / `ToolDescriptor.aliases`、T3 返回值瘦身约定、T4 常驻工具只观察 | Accepted | 2026-12-31 |
| [ADR-0091](ADR-0091-unified-background-job-center.md) | 统一后台任务中心与投递可靠性：`background_jobs` 通用台账 + `BackgroundJobHandler` 调度重试/死信/幂等键 + 聚合定时任务/出站 Webhook/推送/评测/工作流执行历史与管理端任务中心页 | Accepted | 2026-12-31 |
| [ADR-0092](ADR-0092-security-guardrails-and-dlp.md) | 安全护栏与 DLP：`guardrail_policies` 关键词/正则策略（BLOCK/REDACT，INPUT/OUTPUT/TOOL）、PII 自动脱敏、工具结果不可信边界、命中审计 `guardrail.hit` 与管理端策略页 | Accepted | 2026-12-31 |
| [ADR-0093](ADR-0093-cost-guard-pricing-and-budgets.md) | 成本与配额治理（Cost Guard）：`model_prices` 模型单价（cached token 计价）、`usage_records` 扩展 cached/cost、`cost_budgets` 工作区/Agent/用户日/月预算与 429 硬停、成本归因报表与管理端成本页 | Accepted | 2026-12-31 |
| [ADR-0094](ADR-0094-performance-observability-and-slo-gate.md) | 性能可观测与 SLO 门禁：`usage_records.ttft_ms`、窗口 p50/p95/p99（Run/模型/Agent）、LLM/工具耗时分解、`plugento.observability.slo.*` 阈值判定与管理端性能页、`check-slo.mjs` 发版门禁 | Accepted | 2026-12-31 |
| [ADR-0095](ADR-0095-eval-center-v2-feedback-and-benchmark.md) | 评测中心 2.0：LLM Judge / NOT_CONTAINS 匹配、P95/TTFT/成本性能基准、评测集 JSON 导出导入与坏例标注队列 `eval_annotations`（认领/解决/忽略） | Accepted | 2026-12-31 |
| [ADR-0096](ADR-0096-agent-versioning-and-release-gate.md) | Agent 版本化与发布门禁：`agent_profile_versions` 不可变快照 + `agent_profiles` 发布/灰度字段、字段级 diff、评测门禁发布（最近一次评测全通过）、按会话稳定分桶灰度、回滚复制为新版本与管理端「版本与发布」抽屉 | Accepted | 2026-12-31 |
| [ADR-0097](ADR-0097-execution-path-acceleration.md) | 执行链路加速：Harness 同轮只读工具并行（写操作/需确认仍串行）+ 前缀缓存命中率可观测 + 模型路由网关租户隔离响应缓存（精确/规范化）+ 知识检索短 TTL 结果缓存 | Accepted | 2026-12-31 |
| [ADR-0098](ADR-0098-capacity-and-multi-instance-closeout.md) | 容量与多实例收口：`capacity.*` 背压开关与单工作区活跃/排队上限（超限 429、容量状态接口与管理端容量页）、`ClusterLock.tryLock` 定时/后台任务调度 Redis 命名锁（数据库原子 claim 兜底）、`k6-capacity.js` ramp/soak 与 `analyze-capacity.mjs` 拐点报告 | Accepted | 2026-12-31 |
| [ADR-0099](ADR-0099-a2a-v1-dual-interop.md) | A2A v1.0 双向互操作：可选模块 `plugento-a2a`（`features.a2a` 默认关）、出站 Agent Card（JWS/RS256 签名 + JWKS）与 HTTP+JSON/SSE 协议端点（SendMessage/SendStreamingMessage/GetTask/ListTasks/CancelTask/SubscribeToTask，Task↔Run/工作流运行，Artifact↔产物）、OAuth2 `a2a` scope + Agent ACL、入站远程 A2A Agent 登记（凭据加密/信任等级/卡片验签/SSRF 防护）与工作流「A2A Agent」步骤 | Accepted | 2026-12-31 |
| [ADR-0100](ADR-0100-mcp-2026-07-28-stateless-mrtr-tasks.md) | MCP 2026-07-28 规范升级：无状态核心（`_meta` 协议版本/客户端能力、移除 `initialize` 与 `Mcp-Session-Id`、`server/discover`、`Mcp-Method`/`Mcp-Name`、`x-mcp-header`）、MRTR `input_required`/`inputResponses`、Tasks 扩展（`tasks/get|update|cancel` 映射后台任务中心）、`subscriptions/listen`、`CacheableResult`（`ttlMs`/`cacheScope`）、OTel trace 透传与双栈兼容 2025-06-18 | Accepted | 2026-12-31 |
| [ADR-0101](ADR-0101-mcp-apps-ag-ui-a2ui.md) | MCP Apps 与 AG-UI / A2UI 交互协议：网关解析 `_meta.ui.resourceUri` + `resources/read`、`ui://` 资源审查/禁用与 `html_widgets(kind=MCP_APP/A2UI)` 共用沙箱、postMessage JSON-RPC 桥与经 ToolGateway 的 UI 工具调用、A2UI 声明式渲染器（`@plugento/ui/a2ui`）、AG-UI 兼容事件端点 | Accepted | 2026-12-31 |
| [ADR-0102](ADR-0102-agent-skills-and-mcp-registry.md) | Agent Skills（SKILL.md）与 MCP Registry 发现：`skills` 来源/信任/内容指纹与 frontmatter 元数据、`POST /api/v1/admin/skills/import` 与 `GET /{id}/export`（单文件/目录/zip，纯文本技能）、管理端「MCP 发现」只读浏览官方 MCP Registry（SSRF/超时/限流/缓存降级）+ 预填登记 + 知识库 Server Card 生成、MCP 网关 Server 来源/信任字段 | Accepted | 2026-12-31 |
| [ADR-0103](ADR-0103-agentic-security-owasp-asi.md) | Agentic 安全 2.0（OWASP Top 10 2026）：内容污点与指令层级（`<untrusted-content>` 包裹 + Run 污点强制写操作确认）、MCP/插件工具描述与 Schema 指纹 rug-pull 冻结与管理员复核、记忆投毒确定性/可选 LLM 扫描与共享记忆复核队列、`agentic_security_events` 事件中心（映射 ASI01–ASI10）与内置红队评测集 | Accepted | 2026-12-31 |
| [ADR-0104](ADR-0104-agent-identity-and-per-call-authorization.md) | Agent 身份与按次授权：`agent_identities` 工作负载 ES256 密钥（SecretBox 托管私钥、`/.well-known/agent-jwks.json` 发布公钥、轮换/撤销）、RFC 9421 HTTP Message Signatures 出站签名（失败回退现有认证）、RFC 8693 OAuth Token Exchange（AAuth 草案 `agent_token` 兼容默认关闭）、`agent_auth_policies`/`agent_auth_proposals` 按次授权（操作+参数摘要提案 → 工作台/IM 确认 → 一次性 `aat_` 令牌单次消费）、委托链视图/审计/Trace 与管理端「Agent 身份」页 | Accepted | 2026-12-31 |
| [ADR-0105](ADR-0105-agent-governance-center.md) | Agent 治理中心：`agent_governance_profiles`（owner/风险/自主等级/评审周期）与 `agent_governance_change_requests`（复用工作流审批）、治理检查项一键修复、自主等级映射 ToolGateway 策略与高危双人确认、管理端治理中心页与 R2-1/R2-6 共享治理卡片 | Accepted | 2026-12-31 |
| [ADR-0106](ADR-0106-eval-center-v3-trajectory-simulation-online-sampling-and-ab.md) | 评测中心 3.0：轨迹指标（工具选择准确率/步骤/冗余调用/无效工具错误率/首次成功步数）、模拟用户与环境（脚本化多轮 + 会话级 mock 工具/HTTP）、在线抽样评测（确定性抽样 + PII 脱敏 + LLM Judge 低分入坏例标注）、A/B 实验（提示词/模型/Agent 版本胜率与成本差）与发布门禁轨迹阈值 | Accepted | 2026-12-31 |

## 模板

新增文件命名为 `ADR-XXXX-短标题.md`（编号递增，小写英文与连字符），复制下面结构填写：

```markdown
# ADR-XXXX · 标题

- 状态：Proposed | Accepted | Superseded by ADR-XXXX | Deprecated
- 日期：YYYY-MM-DD
- 相关：[对应规格](../product/overview.md)（按实际主题替换为对应文档链接）

## 背景
## 决策
## 后果（正面 / 代价 / 约束）
## 备选方案与否决原因
## 参考
```
