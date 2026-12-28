# ADR-0058 · 可观测性拆分为可选模块与实时监控大盘

- 状态：Accepted
- 日期：2026-12-28
- 相关：[ADR-0005](ADR-0005-agent-run-tracing-mvp.md)、[ADR-0006](ADR-0006-otlp-protobuf-grpc-sampling-trace-ui.md)、[operations/audit-and-tracing.md](../operations/audit-and-tracing.md)、[architecture/overview.md](../architecture/overview.md)

## 背景

运行追踪 MVP（ADR-0005/0006）把 `TraceRecorder` 接口放在 `plugento-kernel-api`，但实现、队列、Worker、存储、保留清理与查询都在 `plugento-kernel` 的 `kernel.trace` 包，OTLP 接入在 `plugento-web`，管理端页面在 `apps/admin` 的 `runs` 功能切片。用户要求这类可观测能力至少作为独立模块/插件拆分出来，并补充实时指标与实时监控大盘。

当前 zip 扩展插件体系实际只支持工具插件（`TOOL_PLUGIN`）与受信任的前端插槽，无法承载带后台采集、存储、定时任务与管理页的完整模块；项目已有的「可选平台模块」模式（Maven 模块 + `PlatformModule` + 能力清单 + `features.*` 开关，如 eval/workflow/knowledge）是更合适的落点。

## 决策

1. **新建可选模块 `plugento-observability`**：依赖 `common`、`kernel-api`、`account`；Bean 常驻，注册 `PlatformModule`（id/能力 `observability`，`adminMenus=["observability"]`，`featureKey=features.observability`，默认开启以保持现有追踪行为）。迁移 `kernel.trace.*`（`TraceRecorderImpl`、Transport/Redis Streams/内存队列、Worker、StoreWriter、TraceJdbc、TraceProperties、TraceQueryService、Retention）与 OTLP HTTP/gRPC 接入到模块的 `observability.trace` / `observability.otlp` 包；`plugento-web` 移除 OTLP/Protobuf/gRPC 依赖。
2. **内核只保留采集端口与兜底**：`TraceRecorder` 与 `TraceIds` 留在 `plugento-kernel-api`；`ChatService`/`ToolGatewayImpl` 仍只调用端口。内核新增 `NoopTraceRecorder`（保留 seq/spanId 语义）与 `@ConditionalOnMissingBean` 兜底配置，模块未装配时核心流程仍可运行。`features.observability` 关闭时 `TraceRecorderImpl` 以 5 秒缓存检查工作区开关，停止入队与指标累计（已有数据保留）。
3. **查询与告警端口独立**：`kernel-api` 新增 `ObservabilityApi`（`trace`/`steps`/`overview` 与 DTO）；`RunAdminApi` 移除 `trace`/`steps` 与相关 DTO，新增 `get(workspaceId, runId)` 与 `legacySteps(runId)`（旧 `run_steps` 兼容回退）。`RunAdminService` 不再依赖 Trace 实现。管理端控制器 `ObservabilityController` 留在 `plugento-web` 薄壳（`ObjectProvider<ObservabilityApi>` + `features.observability` 判断，关闭时 404），路径保持 `/api/v1/admin/runs/{runId}/steps|trace` 不变，新增 `GET /api/v1/admin/observability/overview?window=5|15|60`。
4. **实时指标聚合**：模块内 `RealtimeMetricsAggregator` 在 `TraceRecorderImpl` 入队前（采样之前）按工作区 + 分钟桶累计 Run 完成/失败/取消、耗时样本、Token、LLM/工具调用与错误、按工具统计；保留 65 分钟窗口，每分钟每类最多 400 个耗时样本估算 P95。`ObservabilityService.overview` 合并窗口桶并补充活跃/待确认 Run（`RunAdminApi.list` 总数）、最近 8 条 Run 与追踪管线计数（入队/丢弃/采样丢弃/已写入/失败批次/传输/采样率/存储可用）。指标在进程内存中，不新增表与迁移；重启后重新累计，多实例按实例本地统计。
5. **管理端监控大盘**：新增「监控大盘」页面（运行治理分组，`capability=observability`），页面采用深蓝大屏样式（管理端其余页面保持白蓝企业风，ADR-0003）；KPI 卡片（活跃 Run、成功率、平均耗时、Token、LLM 调用、工具调用）、3 张 ECharts 折线图（运行趋势、Token 趋势、调用与错误趋势）与工具调用 Top CSS 条形排行、最近运行表（点击跳转 `/runs?runId=` 打开追踪抽屉）、追踪管线状态面板；5/15/60 分钟窗口切换，每 3 秒轮询（页面不可见时暂停）。「运行记录」详情按钮仅在具备 `observability` 能力时显示。
6. **图表依赖**：选用 Apache-2.0 的 ECharts 6（`echarts/core` 按需注册 `LineChart`、Grid/Legend/Tooltip、CanvasRenderer），仅随监控大盘路由懒加载；管理端总包预算由 950 KB 调整为 1000 KB（首屏预算不变）。

## 后果

- 正面：运行追踪/OTLP/实时指标从内核剥离为独立可选模块，符合微内核 + 可选模块约定；内核不再依赖 JDBC/Redis/OTLP 实现；新增实时监控大盘与管线健康视图；管理端可按能力开关隐藏入口。
- 代价：多一个 Maven 模块与依赖方向（observability → account 仅为 OTLP 鉴权异常类型）；管理端懒加载 chunk 增加约 180 KB gzip；实时指标为进程内内存态，重启或多实例场景需要后续用 Redis/汇总表补齐。
- 约束：`features.observability=false` 时管理端追踪/监控接口 404、停止采集新 Trace；Trace 表保留策略与迁移不变（迁移仍在 `plugento-app` 统一 Flyway 入口）。

## 备选方案与否决原因

- 做成 zip 扩展插件：当前插件运行时只支持工具插件，无法托管采集/存储/管理页；为可观测单独造后端插件宿主成本过高，否决。
- 保留在 kernel 仅加开关：不满足用户「至少作为插件或单独模块」的要求，且内核持续耦合 TraceJdbc/OTLP 依赖，否决。
- 实时指标直接查 `trace_spans` 聚合：成功 span 默认 0.2 采样会失真，且高频查询加重 Trace 库负载，否决；改为采集侧入队前内存聚合。
- 引入 AntV G2Plot / Recharts / Nivo：ECharts 对折线、面积渐变与深色大屏样式支持最完整、中文生态成熟，且可按需注册控制在约 180 KB gzip；其余方案或更重或大屏表现力不足。

## 参考

- `backend/plugento-observability/`
- `backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/observability/ObservabilityApi.java`
- `backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/ObservabilityController.java`
- `frontend/apps/admin/src/features/observability/`
- `TraceIntegrationTest`、`TraceGrpcIntegrationTest`、`ChatFlowIntegrationTest`、`RealtimeMetricsAggregatorTest`、`TraceRecorderFeatureGateTest`
