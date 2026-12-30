# ADR-0073 · 统一工具类 Utils：plugento-common 通用能力收口

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[overview](../architecture/overview.md)、[testing-and-delivery](../operations/testing-and-delivery.md)、[ADR-0009](ADR-0009-spec-meta-repo.md)

## 背景

rc.5 收口期间，后端多个模块各自复制了同类私有小工具：18 处 `private static String truncate(...)`（空值/换行折叠/省略号语义各不相同）、5 处 `DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")`、`trimToNull`（4 处）、`requireText`（12 处）、审计导出的时间边界解析与 CSV 单元格转义、出站 Webhook 的 HMAC-SHA256 签名与截断等；`plugento-common` 原有 `Texts` / `Numbers` / `Digests` / `Errors` / `Json` / `TokenEstimates` 6 个分散的零业务工具类，调用方仍需四处寻找入口。rc.5 要求：日期等通用能力抽到统一工具类，写成**一个庞大的统一工具类**，不再到处重复实现没有用的东西。

## 决策

### 1. 单一入口：`io.github.xiaou61.plugento.common.util.Utils`

- 在 `plugento-common` 把原 6 个静态工具类并入 `Utils` 并删除旧类（`Texts`、`Numbers`、`Digests`、`Errors`、`Json`、`TokenEstimates`），全仓引用统一为 `Utils.*`：
  - `Errors.message` → `Utils.errorMessage`；`TokenEstimates.estimate` → `Utils.estimateTokens`；`Json.mapper` → `Utils.jsonMapper`；`Json.stringify` / `stringifyOrFallback` / `sha256Hex` / `truncate` / `parseLongOrNull` 等保持原语义。
- `Utils` 按注释分七组，纯静态无状态、不依赖 Spring/MyBatis（仅 Jackson）：
  1. **时间**：`formatDateTime(LocalDateTime)`、`nowDateTimeText()`（`yyyy-MM-dd HH:mm:ss`，提示词内置变量 `datetime` 的唯一口径）、`formatStampUtc(Instant)`（`yyyyMMdd-HHmmss`，导出文件名）、`parseTimeBound(value, endExclusive, field)`（ISO-8601 时刻或 `yyyy-MM-dd`，UTC，左闭右开边界）。
  2. **文本与 CSV**：`truncate`（null → `""`、不劈开代理对）、`truncateOrNull`（null → null）、`oneLine`（换行折叠为空格 + trim + 省略号）、`trimToNull`、`requireText`（统一文案 `field 不能为空且不超过 N 字符`）、`csvCell`（引号转义 + `= + - @ Tab CR` 开头前置单引号防公式注入）。
  3. **数字**：`parseLongOrNull`。
  4. **摘要与签名**：`sha256Hex(String | byte[] | Path)`、`hmacSha256Hex(secret, message)`（小写十六进制，出站 Webhook 签名）。
  5. **JSON**：`jsonMapper`、`stringify`、`stringifyOrFallback`。
  6. **错误**：`errorMessage(Throwable)` / `errorMessage(Throwable, maxLength)`。
  7. **Token 估算**：`estimateTokens`、`truncateToTokens`。

### 2. 收口重复实现

- 18 处私有 `truncate` 删除，按原语义改调 `Utils.truncate` / `Utils.truncateOrNull` / `Utils.oneLine`（空值、换行与省略号行为逐文件比对保持兼容）。
- 5 处提示词内置变量 `datetime` 格式化改调 `Utils.nowDateTimeText()`。
- `trimToNull`（3 处）、`requireText`（文案完全一致的 4 处）改调 `Utils`。
- 审计导出（`AuditLogController`）的 `parseTime` / `FILE_STAMP` / `cell` 与出站 Webhook（`OutboundWebhookDispatcher`）的 `sign` / `truncate` 改为 `Utils.parseTimeBound` / `formatStampUtc` / `csvCell` / `hmacSha256Hex` / `truncateOrNull`。

### 3. 边界与保留

- **不并入 `Utils`**：`AuditChanges` 是请求线程 `ThreadLocal` 的有状态审计差异采集器，属于基础设施而非静态工具，保持独立。
- **暂不强行统一 `requireText` 文案不同**的模块（「不能为空 / 长度不能超过 N」「不能超过 N 字符」等 8 处），避免改变既有 400 错误文案与前端/测试断言；后续需要统一文案时再迁移。
- 约定：跨模块通用纯函数（日期/文本/CSV/摘要/JSON 等）新增时先加到 `Utils`，业务类内不再复制 `truncate`/日期格式化/CSV 转义/HMAC 等私有副本；`Utils` 不依赖业务模块与 Spring。

## 后果

- 正面：一个入口覆盖后端常用小工具；消除 30+ 处重复实现，时间格式、截断、CSV 转义与 HMAC 口径统一；`UtilsTest`（7 用例，含 SHA-256 与 RFC 4231 HMAC 标准向量）守住行为；新模块直接复用、评审成本更低。
- 代价：机械替换约 80 个文件（以 import 与 `Utils.*` 前缀为主，行为不变）；`Utils` 体量较大，但按注释分组且全部为纯静态函数，可通过 IDE 按方法名定位。
- 约束：`truncateOrNull`/`oneLine` 在边界上比旧私有实现更安全（代理对、空值）；`plugento-common` 只新增 test scope 的 `spring-boot-starter-test`，不引入运行时新依赖。

## 备选方案与否决原因

- 保留 6 个小类再新建 `Dates`/`Csv` 等类：工具类越拆越多，调用方仍需到处找入口，不符合本次「一个庞大的统一工具类」要求。
- 把 `AuditChanges` 也塞进 `Utils`：其 `record`/`drain` 依赖请求线程状态，放进静态工具类会混入有状态生命周期。
- 全部 `requireText` 强行统一为一条文案：会改变既有错误提示并可能破坏断言，收益低，暂缓。

## 参考

- [overview.md](../architecture/overview.md)
- [testing-and-delivery.md](../operations/testing-and-delivery.md)
- [ADR-0009 Spec 元仓库](ADR-0009-spec-meta-repo.md)
