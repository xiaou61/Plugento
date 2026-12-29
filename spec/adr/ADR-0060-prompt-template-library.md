# ADR-0060 · 提示词模板库（独立菜单、版本化、变量与片段引用）

- 状态：Accepted（2026-12-29 落地；rc.4）
- 日期：2026-12-29
- 相关：[agents-and-skills.md](../agents/agents-and-skills.md)、[api.md](../api/api.md)、[data-model.md](../architecture/data-model.md)、[ux.md](../frontend/ux.md)

## 背景

系统提示词此前只作为纯文本分别保存在 Agent `agent_profiles.system_prompt`、定时任务 `scheduled_tasks.prompt`、Webhook 触发器 `webhook_triggers.prompt` 与工作流步骤 `steps_json[].prompt` 中：同一套角色/规范提示词在四处复制粘贴，修改没有版本记录、无法回滚，也无法看出某个提示词被谁使用。用户要求单独做一个「提示词菜单」统一管理，并明确不要最小化的复制粘贴版，要完整能力（版本、变量、引用、预览、内置模板）。

## 决策

1. **独立「提示词库」菜单**（管理端 `prompts`，智能体分组，`frontend/apps/admin/src/features/prompts/`）：模板卡片网格 + 关键词/分类筛选 + 内置模板一键导入。
2. **数据模型**：
   - `prompt_templates`：`workspace_id + template_key` 唯一，`name/description/category/tags_json/content/variables_json/current_version/published_version/created_by/created_at/updated_at`。
   - `prompt_template_versions`：不可变版本快照（`version_no` 递增唯一 `(template_id, version_no)`，`content/variables_json/change_note/created_by/created_at`）。
   - **草稿 / 线上双轨**：创建即生成 v1 并自动发布（`published_version=1`）；编辑内容或变量生成新的草稿版本（`current_version+1`），线上版本不变；仅改名称/描述/分类/标签不产生版本；**发布**把任意版本设为 `published_version`（运行时立即生效）；**恢复为草稿**把旧版本内容复制成新的草稿版本，不改变线上版本；`Key` 创建后不可修改（避免 <code v-pre>{{> key}}</code> 引用失效）。
3. **变量与片段引用**：
   - 自定义变量 <code v-pre>{{name}}</code>（`[A-Za-z_][A-Za-z0-9_]*`）：声明 `{name,label,defaultValue,required,description}`，每个版本独立快照，最多 50 个；保留名 `date/datetime/agent_name/user_name/input/previous/payload` 不可声明。
   - 片段引用 <code v-pre>{{> template-key}}</code>：解析被引用模板的**线上版本**并递归渲染（最多 5 层）；保存模板时校验引用的 key 存在、不能引用自身、不能形成循环；运行时或预览遇到缺失/未发布/超深/循环时保留原样并记入 `unresolved`。
   - 解析顺序：绑定处显式 `values` → 运行上下文 `context` → 变量声明默认值；未解析的占位符原样保留，试渲染返回 `unresolved` 列表。
4. **绑定与运行时**：
   - Agent：`agent_profiles` 新增 `prompt_template_id / prompt_version_no / prompt_variables_json`；`promptVersionNo=NULL` 跟随线上版本，非空固定版本；API 入参 `promptTemplateId=0` 表示清除引用改回自定义 `systemPrompt`；自建 Agent 要求 `systemPrompt` 非空或已绑定模板；绑定/更新时校验模板存在、版本存在、必填变量有值（或带默认值）。
   - 定时任务与 Webhook 触发器：同三列（`scheduled_tasks` / `webhook_triggers`），绑定模板时 `prompt` 文本可留空；Webhook 模板上下文额外提供 `payload`（事件 JSON），并保持事件 JSON 追加在渲染结果末尾的现有行为。
   - 工作流步骤：不改表结构，步骤提示词支持内联 <code v-pre>{{> key}}</code> 片段引用；执行时上下文提供 `input/previous/agent_name/date/datetime`，先由模板渲染器展开再走原有 <code v-pre>{{input}}</code>/<code v-pre>{{previous}}</code> 替换。
   - 纯文本提示词同样经过模板渲染器，因此未绑定模板的 Agent/定时任务/Webhook 文本里也可使用 <code v-pre>{{> key}}</code> 与内置变量。
   - 渲染入口统一为 `PromptTemplateApi`（`renderTemplate / renderText / validateBinding`），由 `ChatService`、`ScheduledTaskScheduler`、`WebhookTriggerService`、`WorkflowService` 调用（跨模块只依赖 `kernel-api`）。
5. **引用追踪与删除保护**：`GET /api/v1/admin/prompts/{id}/references` 动态汇总五类引用：`AGENT`、`SCHEDULED_TASK`、`WEBHOOK`、`WORKFLOW`（经 `WorkflowApi.listPromptReferences` 扫描步骤提示词）、`PROMPT_TEMPLATE`（其他模板的 <code v-pre>{{> key}}</code> 片段引用）；仍有引用时删除返回 400 并列出引用方。
6. **试渲染与审计**：`POST /api/v1/admin/prompts/preview` 为只读 dry-run，仅用于编辑器/Agent 向导的实时预览（自动填充 `date/datetime`，可传 `context`），不写操作审计（`ArchitectureGuardTest` 白名单）；其余写接口（创建/修改/删除/发布/恢复/导入内置模板）均标注 `@AuditAction`（`prompt.*`）并记录 `AuditChanges`。
7. **内置模板**：5 个官方模板（`general-assistant` / `customer-service` / `meeting-minutes` / `code-reviewer` / `excel-reconciler`），一键导入为工作区的 v1 线上版本。
8. **内置变量**：`date`（yyyy-MM-dd）、`datetime`（yyyy-MM-dd HH:mm:ss）、`agent_name`（Agent 运行）、`user_name`（触发用户显示名）、`input` / `previous`（工作流步骤）、`payload`（Webhook 事件 JSON）。

## 后果

- 正面：提示词集中可复用，改错可回滚，发布后运行时立即切换；变量使同一模板适配多个 Agent/触发任务；引用关系可查、误删被拦截；管理端与工作流步骤都能用片段组合提示词。
- 代价：新增两张表与三张表的三个列（迁移 `V20261229100000__prompt_template_library.sql`）；运行时每个 Run/触发都会按模板 ID 读取版本并渲染，增加一次或多次数据库读（量级小，未做进程内缓存）；`prompt_templates` 变更通过 `published_version` 生效，不通过重启或缓存失效。
- 约束：模板 Key 创建后不可改；删除被引用模板会被拒绝；恢复旧版本只产生草稿，必须再发布才影响线上；模板变量声明保留名不可占用；<code v-pre>{{> key}}</code> 保存时校验存在与循环；`prompt_template_versions` 只增不改（回滚/恢复都是新增版本）。

## 备选方案与否决原因

- **最小版：只做模板列表 + 复制填入文本**：用户明确否决（“复杂一点呀，肯定不要做最小版”）；无法统一更新、无版本、无引用追踪。
- **无版本动态引用**：改模板即改所有引用方行为，无法回滚与审计对比；故采用草稿/线上双轨 + 版本快照。
- **引入 Langfuse / PromptLayer 等外部 Prompt 管理平台**：多一套部署与数据源，与 Plugento 工作区/权限/审计体系割裂；自建轻量库即可满足。
- **把提示词库合并进技能（skills）**：技能是工作台用户可选注入的提示词，与 Agent 系统提示词/触发任务/工作流步骤的配置期引用语义不同；复用现有技能会导致两套用途混杂，故独立建模并保留技能原语义。

## 参考

- 实现：`backend/plugento-kernel-api/src/main/java/io/github/xiaou61/plugento/kernel/api/admin/PromptTemplateApi.java`、`backend/plugento-kernel/src/main/java/io/github/xiaou61/plugento/kernel/application/PromptTemplateService.java`、`backend/plugento-web/src/main/java/io/github/xiaou61/plugento/web/PromptAdminController.java`、`frontend/apps/admin/src/features/prompts/`、`AgentWizardDrawer.tsx`、`ScheduledPage.tsx`、`WebhooksPage.tsx`、`WorkflowPage.tsx`
- 测试：`backend/plugento-app/src/test/java/io/github/xiaou61/plugento/PromptTemplateIntegrationTest.java`、`frontend/apps/admin/src/features/prompts/diff.test.ts`
