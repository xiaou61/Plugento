# ADR-0041 · 前端扩展点 2.0（受控插槽注册表）

- 状态：Accepted
- 日期：2026-12-24
- 相关：[前端体验](../frontend/ux.md)、[扩展与槽位](../extensions/extensions-and-slots.md)、[ADR-0027 前端模块化](ADR-0027-frontend-modular-architecture.md)

## 背景

原「明确不纳入 rc.3」的前端扩展点 2.0 现纳入 rc.3：需要在 `@plugento/plugin-ui` 暴露受控扩展点注册 API，内置功能与（未来）插件走同一接口，避免不可信代码扩大宿主攻击面。

## 决策

1. **插槽集合**（`ExtensionSlotName`）：`message.action`（消息操作）、`composer.toolbar`（输入区工具栏）、`session.sidebar`（会话侧栏）、`run.detail.tab`（运行详情 Tab）、`settings.section`（设置分区）、`file.previewer`（文件预览器）。
2. **注册表**：`ExtensionRegistry` 以 `Map<slot, ExtensionContribution[]>` 保存 `{id, slot, title?, order?, component}`；同插槽内按 `order`（默认 100）升序，重复 `id` 忽略；`register` 返回注销函数；`useSyncExternalStore` 驱动 `ExtensionSlot` 重渲染。
3. **受控渲染**：`ExtensionSlot` 只把宿主显式传入的上下文 props 交给扩展组件（如 `content/eventId/mine`），不注入应用 store/token/DOM；扩展只能通过 props 回调与宿主交互；无贡献时渲染 `null`。
4. **内置功能同一接口**：`apps/web/src/extensions/builtinExtensions.tsx` 注册 `builtin.chat-message.copy` 到 `message.action`，聊天消息行通过 `<ExtensionSlot slot="message.action" .../>` 渲染；常规内置交互（编辑/撤回）保留在宿主组件内，不受扩展注册表影响。
5. **诚实边界**：本期扩展组件是宿主内注册的 React 组件（受信任代码，编译期/内置注册），尚未开放远程插件 bundle 自动注入；插件 UI 仍经 `PluginFrame` iframe 与 `plugin-ui/v1` 承载。远程插件向插槽贡献代码需在后续 ADR 定义签名/加载策略后再开放。

## 后果（正面 / 代价 / 约束）

- 正面：内置与插件共享插槽契约，新界面挂载点有唯一注册入口，易于按插槽裁剪。
- 代价：插槽增加少量运行时开销；扩展组件异常会冒泡到 React 错误边界（宿主未按插槽包错误边界）。
- 约束：扩展组件不得读取全局 Cookie/存储或直接调用 `fetch`；传入 props 必须最小化；远程代码注入前必须补威胁模型。

## 备选方案与否决原因

- 服务端下发远程 React 模块：供应链风险高，本期不做。
- 现有 `SlotType` 槽位直接扩展前端组件：槽位是后端能力选择（单 active 实现），与前端多点贡献模型不符。

## 参考

- `frontend/packages/plugin-ui/src/index.tsx`、`frontend/apps/web/src/extensions/builtinExtensions.tsx`
