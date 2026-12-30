# Frontend E2E

两类入口，均不写入真实凭据（用环境变量）：

```bash
# 零依赖 HTTP smoke：登录 → 会话列表 → 创建会话 →（可选）发起 Run 并等待终态 → 删除会话
E2E_BASE_URL=http://localhost:8080 E2E_USERNAME='<username>' E2E_PASSWORD='<password>' node frontend/e2e/smoke.mjs

# 可选：连同 Run 全链路（需要目标环境有可用默认模型/Agent，会真实发起一次 Run）
E2E_RUN_FLOW=1 E2E_AGENT_ID=<id> E2E_RUN_TIMEOUT_MS=60000 \
  E2E_BASE_URL=http://localhost:8080 E2E_USERNAME='<username>' E2E_PASSWORD='<password>' node frontend/e2e/smoke.mjs

# Playwright 管理端登录 smoke（需先在本目录 pnpm install && pnpm exec playwright install chromium）
cd frontend && pnpm install && cd e2e && E2E_BASE_URL=http://localhost:8080 E2E_USERNAME='<username>' E2E_PASSWORD='<password>' pnpm test
```

`playwright.config.ts` 的 baseURL 取 `E2E_BASE_URL`；`admin-login.spec.ts` 验证管理员登录后进入「插件管理」导航。
`smoke.mjs` 只依赖 Node 18+ fetch，可在 CI 或本机快速确认前后端联调。`E2E_USERNAME`、`E2E_PASSWORD` 必须由环境提供，代码不带默认凭据。

## 发版前固定执行流程（0.0.1，ADR-0078）

Playwright 未接入 CI（浏览器与已部署实例成本高），作为**发版前固定流程**执行：

1. **环境**：隔离/预发或测试实例（不要对生产库跑破坏性数据），后端与前端构建产物已部署，健康检查 `/actuator/health` 为 UP；
   `E2E_USERNAME` / `E2E_PASSWORD` 为测试管理员（只放在执行环境变量，不写入仓库或截图）。
2. **API smoke**：执行 `node smoke.mjs`；若环境已配置可用默认模型/Agent，再执行 `E2E_RUN_FLOW=1 node smoke.mjs`
   验证「创建会话 → 发起 Run → 终态 COMPLETED → 删除会话」。
3. **Playwright**：`cd frontend/e2e && pnpm test` 验证管理端登录与导航。
4. **手工核心链路**：按 [spec/operations/testing-and-delivery.md](../../spec/operations/testing-and-delivery.md) §1.4
   过一遍工作台（登录/切 Agent/新建会话/发消息 SSE/工具确认卡/产物/分页/协作）与管理端核心页。
5. **数据清理**：`smoke.mjs` 在结束时删除自己创建的会话；手工测试创建的测试会话/成员/Webhook 等同样删除或停用；
   确认测试数据与凭据未回写仓库。
6. **记录**：在发布说明或 PR 中记录执行时间、环境类型与结果（通过/受限/缺陷 Issue）；发现缺陷另开 issue 修复后再发版。
