# ADR-0076 · 应用包导出/导入（Portable App Package）

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[overview](../architecture/overview.md)、[ADR-0060](ADR-0060-prompt-template-library.md)、[ADR-0068](ADR-0068-personal-access-tokens.md)、[ADR-0074](ADR-0074-hitl-workflow-approval.md)、[ADR-0075](ADR-0075-workflow-step-retry-timeout.md)

## 背景

主题 #116「开放平台与应用发布」要求把 Agent + 工作流 + 知识库绑定 + 提示词模板打包为可发布应用并支持导出/导入（可移植包），以便同一应用在不同工作区/环境间迁移、备份与分享。现有 AgentProfile、提示词模板库（ADR-0060）与工作流（ADR-0045/0051/0074/0075）都只支持本工作区内增删改，没有跨工作区/跨环境的可移植格式；工作流步骤与提示词模板均引用工作区内的数字 ID（agentProfileId、promptTemplateId、审批人 userId），无法直接带走。

## 决策

### 1. 应用包格式（JSON，无新增数据表）

`plugento.app-package` v1：

```json
{
  "format": "plugento.app-package",
  "version": 1,
  "exportedAt": "2026-12-30T08:00:00Z",
  "agent": {
    "sourceId": 12, "name": "...", "description": "...", "systemPrompt": "...", "icon": "📦",
    "avatar": {"shape":"circle","color":"blue","material":"flat","expression":"natural"},
    "category": "...", "skillKeys": [], "runtimeKind": "NATIVE",
    "pluginKeys": null, "knowledgeBaseKeys": null, "promptVariables": {},
    "promptTemplate": {"key": "...", "name": "...", "description": "...", "category": "...",
                       "tags": [], "content": "...", "variables": [...]}
  },
  "workflows": [
    {"name": "...", "description": "...", "enabled": true,
     "steps": [{"name": "...", "type": "agent|approval|condition", "...": "同 WorkflowApi.StepInput"}]}
  ]
}
```

- **提示词模板**：Agent 绑定模板时导出实际生效内容——有 `promptVersionNo` 取该固定版本，否则取线上版本（`publishedContent` 回退草稿 `content`），并带变量声明；不导出模板 ID 与版本历史。
- **工作流**：只导出 `steps` 中**所有 Agent 步骤都引用该 Agent** 且至少有一个 Agent 步骤的工作流（含 approval/condition 步骤与超时/重试/审批模式配置）；导出时 Agent 步骤的 `agentProfileId` 置空、审批步骤的 `approverUserIds` 置空（用户 ID 不跨环境），审批 `approvalMode`/`timeoutMinutes` 保留；纯审批/纯条件工作流不随应用打包（可单独在目标环境创建）。
- **不打包**：模型配置（`modelProfileId`）、配额（quota）、知识库/插件/技能本体（只保留 `knowledgeBaseKeys`/`pluginKeys`/`skillKeys` 引用，目标环境缺省时按原有语义不生效/不限制）、已发布的数据与运行记录、密钥。

### 2. 接口（仅 ADMIN，`/api/v1/admin/app-packages`）

- `GET /api/v1/admin/app-packages/{agentProfileId}/export` → `AppPackage` JSON；审计 `app-package.export`（targetId=agentProfileId）。工作流模块未启用或无权限时 `workflows=[]`。
- `POST /api/v1/admin/app-packages/import`（body=应用包）→ `ImportResult{agent, promptTemplateId, promptTemplateCreated, workflowIds}`；审计 `app-package.import`（targetId=新 Agent id）。

### 3. 导入语义

1. **校验**：`format` 必须为 `plugento.app-package`、`version=1`、`agent` 非空且 `name` 非空、工作流 ≤20 个、含工作流时要求 `features.workflow` 启用且工作流模块可用（否则 400）。
2. **提示词模板**：按 `key` 查找当前工作区已有模板——存在则复用其 ID（不覆盖既有内容；若其无线上版本则发布当前版本）；不存在则创建模板（`changeNote="导入应用包"`，创建即发布当前版本）并记录 `promptTemplateCreated=true`。Agent 以该模板 ID 绑定且 `promptVersionNo=null`（跟随线上版本，实际内容与导出时生效内容一致）。
3. **Agent**：新建 Agent（`enabled=true`、`isDefault=false`、`modelProfileId=null` 使用默认模型、`quota=null`），复制名称/描述/系统提示词/图标/头像/分类/skillKeys/runtimeKind/pluginKeys/knowledgeBaseKeys/promptVariables；ID 由数据库生成。
4. **工作流**：逐个新建工作流定义，Agent 步骤的 `agentProfileId` 重映射为新 Agent ID；审批步骤 `approverUserIds=[]`（未指定审批人=目标工作区任意 ADMIN，需重新指定时再编辑）、保留 `approvalMode`/`timeoutMinutes`；Agent 步骤保留 `timeoutSeconds`/`maxRetries`；condition 步骤保留条件与跳转目标。
5. **失败补偿**：导入过程非单事务；若任一步骤抛异常，尽力删除本次已创建的工作流、Agent 与新建模板（复用已有模板不删），再返回错误。
6. **重复导入**：每次导入都会新建 Agent 与工作流（允许同名）；同名模板复用，不产生重复模板。

### 4. 本期不包含

应用级 API Key/独立权限（导入后 Agent 继承默认 ACL 规则）、Chat SDK/网页嵌入、知识库文档内容与插件/技能包的打包、模型配置迁移、跨版本升级迁移器（version 仅 1）、应用包签名/校验和。

## 后果

- 正面：单个 JSON 即可把「Agent + 提示词模板 + 关联工作流（含审批与超时/重试配置）」迁移到其他工作区/环境；无新增表/迁移，导入失败有补偿清理；模板按 key 幂等复用。
- 代价：引用型配置（模型、知识库文档、插件/技能本体、审批人）需目标环境自行准备；纯审批工作流不随包导出；导入不做事务包裹（依赖补偿删除）。
- 约束：仅 ADMIN；应用包不含任何密钥与用户/模型 ID；模板内容取导出时生效版本。

## 备选方案与否决原因

- 新建 `app_packages` 表持久化应用：0.0.1 只需导出文件/JSON 流转（CLI、API、文件），持久化版本管理留给后续应用市场。
- 打包模型/配额/用户 ID：跨环境无意义且可能泄露工作区配置；导入后使用目标环境默认值更安全。
- 连同全部工作流导出：会带出其他 Agent 的引用，导致包不可移植；只导出仅引用本 Agent 的工作流。

## 参考

- [ADR-0060 提示词模板库](ADR-0060-prompt-template-library.md)
- [ADR-0074 HITL 审批节点增强](ADR-0074-hitl-workflow-approval.md)
- [ADR-0075 工作流 2.0 步骤级超时与重试](ADR-0075-workflow-step-retry-timeout.md)
- [api.md](../api/api.md)
