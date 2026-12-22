# ADR-0027 · 前端模块化架构（路由壳 + feature 切片 + app-kit）

- 状态：Accepted
- 日期：2026-12-22
- 相关：[frontend/ux.md](../frontend/ux.md)、[api/api.md](../api/api.md)、[operations/testing-and-delivery.md](../operations/testing-and-delivery.md)、[ADR-0011](ADR-0011-agent-execution-port-and-module-registry.md)

## 背景

`frontend/apps/admin/src/App.tsx` 已达 5,600+ 行（36 个 `useState`、81 处 `apiRequest`、27 个内联 `ModalForm`），`McpGatewayPanel.tsx` 1,556 行，`apps/web/src/App.tsx` 1,263 行；无路由（tab 仅存内存，刷新回默认页）、无领域 API 层（131 处 `/api/v1` 字符串散落、类型重复定义）、无请求缓存/取消/统一错误处理、无 lint/组件测试；`@plugento/ui` 全量 `export *`，admin 单包 1.85MB 无路由拆包。接口能力清单已返回 `modules[].adminMenus`，但前端仍用硬编码布尔值拼菜单。继续按页往单文件堆会持续放大合并冲突、包体和维护成本。

## 决策

1. **路由壳 + URL 即状态**：引入 React Router。管理端使用 `basename=/admin`，每个页面有独立 URL（`/admin/agents`、`/admin/knowledge`、`/admin/settings` 等），刷新/直达/后退可用；默认 `/` 重定向到 `/agents`。工作台后续采用 `/` 与 `/chat/:sessionId` 等路由。
2. **按业务 feature 垂直切片**：每个页面/域一个 `features/<domain>/`（`index.ts` 路由声明 + `api.ts` + `types.ts` + 页面/组件 + 私有样式），只通过 `shared/`、`@plugento/core`、`@plugento/ui`、`@plugento/app-kit` 复用；feature 之间禁止深层相互 import（ESLint 约束）。新增可选模块只需增加 feature 并声明 `capability`，不再改管理端主文件。
3. **能力清单驱动菜单与路由**：新增 `@plugento/app-kit` 的 `CapabilitiesProvider`（基于 `/api/v1/capabilities`，带 TanStack Query 缓存与手动 refresh）；路由 registry 汇总 feature 声明，菜单与路由用同一份 registry 并按 `capabilities` 过滤，替代硬编码 `knowledgeEnabled/gatewayEnabled/...` 布尔状态。
4. **共享应用层 `@plugento/app-kit`**：承载 `AuthProvider`（`/auth/me`、登录、退出、管理员校验）、`CapabilitiesProvider`、`AppProviders`（QueryClient）及后续 `useAsyncQuery/useMutation` 约定；web/admin 共用，不再各写一套启动状态机。`@plugento/core` 仍保持框架无关，提供统一 `ApiClient`（`api.get/post/put/patch/delete/upload`、`ApiError`、204/错误体/表单处理）与按领域拆分的 API 函数；旧的 `apiRequest(path, _token, init)` 保留为迁移期兼容层。
5. **`@plugento/ui` 受控导出与样式分层**：长期只导出设计 token、通用布局/状态组件与实际使用的 AntD 组件/图标白名单；业务应用仍只从 `@plugento/ui` 导入（ESLint 强制）。共享布局/组件样式放 ui，feature 私有样式随 feature 目录，静态布局不写内联 style；逐步支持 CSS Modules/统一前缀。
6. **工程化门槛**：根前端引入 ESLint（flat config，禁止业务代码直接 import antd 系列/跨 app、禁止 core 依赖 React）、Prettier、Vitest + Testing Library（`jsdom`），CI 增加 `lint`、`test`、`typecheck`（`pnpm -r build` 已含 tsc）；E2E 复用 `frontend/e2e` 并扩展关键路径。
7. **分阶段迁移、不改行为**：
   - **Phase 0**：ADR/规范 + 工具链 + `@plugento/app-kit`/core API 客户端 + 管理端路由壳（原页面组件先复用，仅 URL 化并接入 Auth/Capabilities Provider）。
   - **Phase 1**：抽出 admin 低风险页面（layout/auth/shared、members/logs/usage/scheduled/webhooks/settings/access/external）。
   - **Phase 2**：抽出 admin 重页面（models/slots/extensions/agents/skills/knowledge/runs/gateway/mcp-gateway），`McpGatewayPanel` 迁入 feature 并路由懒加载。
   - **Phase 3**：拆分 `apps/web` 为 sessions/chat/auth feature，抽取引用/纪要/记忆抽屉。
   - **Phase 4**：`@plugento/ui` 导出收口、样式迁移、测试覆盖与 bundle 预算。

## 后果

- 正面：单文件不再无限膨胀；URL 可分享/可刷新；页面可路由级 code-split；Auth/Capabilities/请求层统一；新增模块改动面小；前端具备可执行的架构守卫与测试门槛。
- 代价：引入 React Router、TanStack Query、ESLint/Prettier/Vitest 依赖与少量初始配置；迁移期间旧 `apiRequest` 兼容层与 legacy 页面组件并存，需按阶段清理；生产 nginx 需保证 `/admin/*` 回退到 `admin/index.html`（SPA history fallback）。
- 约束：业务应用不得直接依赖 antd/ant-design-x/pro-components；`@plugento/core` 不引入 React；feature 不得跨域深层引用；Phase 0 不改变现有页面行为与样式。

## 备选方案与否决原因

- **只拆文件不加路由/数据层**：解决不了刷新丢页、类型/请求重复、状态耦合，否决。
- **引入 Next.js/Remix 等全栈框架**：当前是纯静态前端 + Java 后端 API，迁移成本高且无 SSR 需求，否决。
- **引入 Redux/Zustand 管理全部状态**：大部分是服务端数据，TanStack Query 足够；局部 UI 状态用组件 state，避免再造全局 store。
- **微前端（Module Federation）**：当前可选模块 UI 均内置，多包共用 `@plugento/ui` 即可；除非第三方插件需要独立 admin 页面再考虑。

## 参考

- [frontend/ux.md](../frontend/ux.md)（路由、feature 结构、工程化约定）
- [ADR-0003](ADR-0003-clean-white-blue-enterprise-ui.md)（白蓝企业 UI 与 `@plugento/ui`）
- [ADR-0011](ADR-0011-agent-execution-port-and-module-registry.md)（能力清单）
