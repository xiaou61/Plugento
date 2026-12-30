# ADR-0071 · 审计日志合规导出（XLSX / CSV / JSON）

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[audit-and-tracing](../operations/audit-and-tracing.md)、[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[ADR-0058](ADR-0058-observability-module-and-realtime-dashboard.md)

## 背景

主题 #118「全链路权限治理与 HITL 审批升级」要求提供审计导出与合规报表能力：按时间、操作者、资源导出审计日志，且脱敏规则不变。现有 `GET /api/v1/admin/audit-logs` 只支持「关键字 / 动作 / 成功状态」分页列表，无法按时间窗口、操作者或资源（targetType/targetId）筛选，也不支持离线交付（Excel 审阅）；若让管理员手工复制列表页，既不可回溯也不方便合规留档。`audit_logs` 写入侧已由 `WebAuditSupport` 完成敏感键脱敏（`******`）与长度截断，导出必须只搬运已落库的脱敏内容，不能引入任何未脱敏字段。交付格式按用户偏好以 XLSX 为主（另保留 CSV/JSON 供脚本与接口集成）。

## 决策

### 1. 接口与筛选

- 新增 `GET /api/v1/admin/audit-logs/export`（ADMIN；位于 `/api/v1/admin/**` 管理员路径内）：
  - `from` / `to`：半开区间 `[from, to)`，支持 ISO-8601 时刻（如 `2026-12-30T08:00:00Z`）或 `yyyy-MM-dd`（`from` 取 UTC 当日零点、`to` 取 UTC 次日零点）；格式非法或 `from >= to` 返回 400。
  - `actor`：按 `actor_username` 或 `actor_display_name` 模糊匹配；`targetType` / `targetId` / `action` 精确匹配；`success`、`keyword` 语义与列表接口一致（关键字匹配操作人/显示名/描述/动作/路径/target_id）。
  - `limit`：默认 1000、最大 5000（超出夹取），`<=0` 返回 400；按 `id DESC` 返回最近记录。
  - `format`：`xlsx`（默认）、`csv`、`json`，其他值 400。
- 工作区隔离与列表一致：`workspace_id IN (工作区, 0)`（`workspace_id=0` 的全局认证事件一并包含）。

### 2. 输出格式

- **XLSX（默认）**：Apache POI `XSSFWorkbook` 生成单工作表 `audit-logs`；第 1 行固定 18 列表头 `id,createdAt,actorUsername,actorDisplayName,actorRole,action,description,httpMethod,path,targetType,targetId,statusCode,success,errorMessage,requestJson,changesJson,ip,userAgent`；所有单元格以 `setCellValue(String)` 写为字符串单元格，不会成为公式（天然规避公式注入）。
- **CSV**：UTF-8 带 BOM（Excel 直接打开中文不乱码）；同一 18 列表头；含逗号/双引号/换行的单元格用双引号包裹并把 `"` 转义为 `""`；以 `=`、`+`、`-`、`@`、Tab、CR 开头的单元格前置单引号，防止电子表格公式注入（CSV injection）。
- **JSON**：`AuditLogView[]`（字段与列表接口一致），UTF-8。
- 响应头：`Content-Type` 分别为 `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`、`text/csv;charset=UTF-8`、`application/json`；均带 `Content-Disposition: attachment; filename="audit-logs-<UTC yyyyMMdd-HHmmss>.<xlsx|csv|json>"`。

### 3. 脱敏与审计留痕

- 导出层只读取 `audit_logs` 已落库列（敏感键在写入侧已被 `WebAuditSupport` 替换为 `******`、JSON 截断 4000 字符），不再接受或拼接任何原始请求；导出响应不包含比列表接口更多的字段。
- 导出行为本身经 `@AuditAction(action="audit.export")` 记录审计（`target_type=audit-log`，查询参数记入 `request_json` 且经同一套脱敏规则处理）。
- 实现：`AuditLogController.export` 解析时间与格式 → `AuditLogService.export` 校验 `from/to`、夹取 `limit`、清洗筛选串（≤200 字符）→ `AuditLogMapper.listForExport` 动态 SQL（按 `workspace_id`、`keyword`、`action`、`success`、`actor`、`targetType`、`targetId`、`created_at` 范围过滤）。XLSX 生成在 `plugento-web` 显式引入 `org.apache.poi:poi-ooxml:5.3.0`（与 `plugento-knowledge` 已有解析依赖同版本，不新增额外版本）。

### 4. 本期不包含

定时合规报表任务/邮件发送、导出任务表与对象存储下载链接、跨工作区合并导出、PDF 格式、前端「导出」按钮（管理端可先用接口/脚本）。

## 后果

- 正面：管理员可按时间窗口、操作者与资源一键导出审计记录用于合规审阅与离线留存；默认 XLSX 可直接交业务/合规审阅；CSV 保留给脚本消费且无公式注入风险；脱敏口径与列表完全一致，导出本身也留痕可追溯。
- 代价：同步导出最大 5000 行（含截断后的 JSON 字段），XLSX 在内存中构建可能占用数十 MB；更大批量需分页多次导出或用后续异步导出。
- 约束：仅 ADMIN；导出内容依赖写入侧脱敏，任何新增敏感字段必须同步加入 `WebAuditSupport.SENSITIVE_KEYS`（既有约定）。

## 备选方案与否决原因

- 只提供 CSV：用户偏好导出以 XLSX 为主，CSV 在 Excel 打开还有乱码/公式注入问题（需 BOM 与前置单引号兜底）。
- 仅在现有列表接口上加 `from/to/actor/targetType` 参数：仍是分页 JSON，不满足离线报表交付。
- 导出时再读业务表做「更完整」的报表：会绕过审计脱敏与截断规则，也可能泄露未脱敏原文；导出只搬运审计表既有内容。
- 异步导出任务 + 下载链接：0.0.1 引入新表/任务/存储与清理负担，5000 行同步返回已覆盖常见合规窗口，后续按需扩展。

## 参考

- [audit-and-tracing.md](../operations/audit-and-tracing.md)
- [api.md](../api/api.md)
- [security-and-config.md](../operations/security-and-config.md)
- [ADR-0058 可观测性模块与实时监控大盘](ADR-0058-observability-module-and-realtime-dashboard.md)
