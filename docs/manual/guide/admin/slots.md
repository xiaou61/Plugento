# 槽位绑定

「能力接入 → 槽位绑定」展示 Plugento 的 14 个可替换能力槽位，用来在不改代码的情况下切换平台能力实现（例如确认策略、执行器）。

![槽位绑定：14 个槽位按作用域分组](/images/06-slots.png)

## 两个作用域分组

| 分组 | 槽位 | 作用范围 |
| --- | --- | --- |
| **Agent 运行能力** | HARNESS、CONTEXT、POLICY、TRIGGER | 自建（NATIVE）Agent 的运行链路 |
| **平台基础设施** | MODEL_PROVIDER、TOOL_PROVIDER、MCP_HOST、CHANNEL、EXECUTOR、FILE_STORAGE、IDENTITY、EXTENSION_SOURCE、UI、TELEMETRY | 全平台共用 |

每张卡片显示该槽位的说明、当前实现，以及「可切换 / 仅内置实现」标签：

- **登记了多个实现的槽位**：在卡片上直接点「切换为」对应实现（当前项高亮禁用），不需要拖拽。
- **只有一个实现的槽位**：只读展示。

## 切换的影响

- 切换**立即对全平台生效**，服务重启后恢复默认实现；Agent 级的运行底座、技能与提示词在「Agent 市场」按 Agent 配置。
- 常见用法：把 `POLICY`（确认策略）切到严格模式，让所有工具调用都必须人工确认（适合敏感操作阶段），用完再切回默认策略。
- 每次切换都会写入操作日志（审计动作 `slot.bind`）。
