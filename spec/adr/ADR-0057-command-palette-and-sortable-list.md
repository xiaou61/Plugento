# ADR-0057 · 命令面板与拖拽排序组件（cmdk + dnd-kit）

- 状态：Accepted（2026-12-28 封装进 `@plugento/ui`；`SortableList` 已接入管理端工作流步骤排序，`CommandPalette` 尚未接入页面）
- 日期：2026-12-28
- 相关：[frontend/ux.md](../frontend/ux.md)、[ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)

## 背景

`@plugento/ui` 已统一封装 Ant Design 6 / Ant Design X 2 / ProComponents 3，业务应用只从它导入组件。对照一份常见 React 开源组件清单（Sonner、cmdk、Input OTP、Number Flow、Embla Carousel、dnd-kit、React DayPicker、React Dropzone、TanStack Table、Floating UI），大部分能力 AntD 6 已有等价物（`App.useApp().message`、`Input.OTP`、`Carousel`、`Calendar/DatePicker`、`Upload.Dragger`、`Table/PagedTable`、`Tooltip/Popover`），只有两处是真实缺口：

- **命令面板**（⌘K 搜索跳转/执行命令）：AntD 没有等价物，`AutoComplete` 撑不起分组、键盘选中与空态。
- **拖拽排序**：工作流步骤等列表目前只能增删不能拖动；dnd-kit 已作为 ProComponents 3 的传递依赖在锁文件里（core 6.3.1 / sortable 10.0.0 / modifiers 9.0.0 / utilities 3.2.2）。

## 决策

1. **只引入 cmdk 与 dnd-kit 两个库**，声明为 `@plugento/ui` 的直接依赖；其余清单组件不引入，避免与 AntD 6 形成两套 toast / 日期 / 表格 / 浮层。
2. **`CommandPalette`**（`frontend/packages/ui/src/CommandPalette.tsx`）：cmdk 负责过滤与键盘导航，外壳用 AntD `Modal`（`footer=null`、无关闭按钮、`destroyOnHidden`，打开后聚焦输入框）以沿用白蓝企业风与中文 locale。对外只暴露 `open / onOpenChange / items / placeholder / emptyText / label`；条目为 `{ id, label, group?, description?, keywords?, icon?, shortcut?, disabled?, onSelect }`，`id` 作 cmdk `value`，`label`/`description`/`keywords` 自动作为搜索关键词，按 `group` 分组，选中后先 `onSelect` 再关闭。
3. **`SortableList`**（`frontend/packages/ui/src/SortableList.tsx`）：基于 `@dnd-kit/core` + `@dnd-kit/sortable`，`PointerSensor`（移动 4px 才激活）+ `KeyboardSensor`（空格拿起、方向键移动、空格放下、Esc 取消，中文无障碍播报），`restrictToVerticalAxis` 仅垂直移动；对外暴露 `items / getId / onReorder(next) / renderItem(item, index, handle) / disabled / className`，`handle` 是内置的 `HolderOutlined` 拖动手柄节点（`aria-label="拖动排序"`），业务代码不接触 dnd-kit 类型。
4. **样式集中在 `packages/ui/styles/base.css`**：`.plugento-command-*` 与 `.plugento-sortable-*` 只引用 `--pl-*` 令牌（选中项浅蓝底、圆角 8/4、细边框），`prefers-reduced-motion` 下关闭拖拽过渡。
5. **版本与 ProComponents 传递依赖对齐**（`^6.3.1` / `^9.0.0` / `^10.0.0` / `^3.2.2`），pnpm 去重后 dnd-kit 不新增安装体积。
6. **接入范围**：`SortableList` 已接入管理端工作流编辑弹窗的步骤排序（步骤草稿带前端稳定 `key`，卡片头部放拖动手柄；条件分支目标按序号存储，重排后由 `reorderSteps` 按原指向换算，不再向后的目标重置为默认「下一步」并提示）；管理端/工作台 ⌘K 入口等其余场景待后续按需接入 `CommandPalette`。

## 后果

- 正面：补齐命令面板与拖拽排序两个通用能力，样式与交互沿用白蓝企业风与中文文案；dnd-kit 复用既有传递依赖，几乎不增加产物体积。
- 代价：新增 `cmdk@1.1.1`（含 `@radix-ui/react-dialog` 等传递依赖）；引用 `CommandPalette` 的应用入口会打入 cmdk，受 `pnpm bundle:check` 体积预算约束。
- 约束：业务应用只能从 `@plugento/ui` 导入 `CommandPalette` / `SortableList`，不得直接依赖 cmdk / dnd-kit；升级 dnd-kit 时保持与 ProComponents 声明的版本一致，避免锁文件出现两份。

## 备选方案与否决原因

- 用 AntD `AutoComplete`/`Select` 拼命令面板：没有分组过滤、键盘选中与空态语义，体验差。
- 引入清单里全部 10 个库：7 个与 AntD 6 能力重复且样式体系冲突（shadcn/Tailwind 风格），还会挤占体积预算。
- 自写指针拖拽排序：键盘无障碍与碰撞检测成本高，dnd-kit 已在包内且成熟。
- 用 cmdk 自带 `Command.Dialog`：自带 Radix Dialog 浮层，与 AntD Modal 的遮罩/动画/主题不一致。

## 参考

- 实现：`frontend/packages/ui/src/CommandPalette.tsx`、`SortableList.tsx`、`packages/ui/package.json`、`packages/ui/styles/base.css`、`packages/ui/src/index.tsx`；接入：`frontend/apps/admin/src/features/workflow/WorkflowPage.tsx`、`steps.ts`
- 测试：`frontend/packages/ui/src/CommandPalette.test.tsx`、`SortableList.test.tsx`、`frontend/apps/admin/src/features/workflow/steps.test.ts`
