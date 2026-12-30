# ADR-0069 · 通用 ACL 扩展：组织单元主体（ORG）与统一查询/判定接口

- 状态：Accepted（2026-12-30 落地，目标版本 `0.0.1-rc.5`）
- 日期：2026-12-30
- 相关：[api](../api/api.md)、[security-and-config](../operations/security-and-config.md)、[data-model](../architecture/data-model.md)、[ADR-0037](ADR-0037-session-collaboration-enhancements.md)、[ADR-0065](ADR-0065-knowledge-wiki-and-document-acl.md)

## 背景

rc.3 通用 ACL（`acl_entries` + `AclApi`）只支持 `USER` / `ROLE` 两类主体，且仅提供按单个资源列出/授予/撤销的接口（ADR-0037）。企业落地时按「部门/组织单元」批量授权是高频诉求：组织单元由 `org_units`（`parent_id` 构成树）与 `org_unit_members` 维护，SCIM Groups 也会映射为组织单元。同时管理员需要跨资源查看本工作区的全部 ACL 条目、验证「某用户对某资源到底有没有权限」，用于审计排查。主题 #118 的「全链路权限治理」要求 ACL 主体覆盖用户/角色/组织单元，并提供管理端统一权限查看。

## 决策

### 1. ORG 组织单元主体

- `acl_entries.subject_type` 允许 `USER` / `ROLE` / `ORG` 三值（列长度 `varchar(16)` 不变，无需迁移）；`ORG` 的 `subject_id` 为组织单元 ID 的十进制字符串（≤64 字符）。
- 继承语义：授予某组织单元的条目对该单元成员的**直属单元及其全部上级单元**生效——即判定时取用户所在组织单元集合向上回溯到根（`OrgApi.listEffectiveUnitIds`），与条目的 `subject_id` 比对。上级单元授权自动覆盖下级单元成员；子单元授权不影响父单元其他成员。
- 判定顺序不变：资源无条目默认允许；有条目时仅命中主体允许；`DENY` 优先于 `ALLOW`；`ADMIN` 恒放行；按 `workspace_id` 隔离。
- 授予校验：`ORG` 主体要求 `subject_id` 是当前工作区已存在的组织单元，否则 400（`组织单元不存在`）；非数字直接 400。组织治理模块未装配时 `ORG` 主体无法匹配、也无法授予。
- 联动清理：删除组织单元时（`OrgService.deleteUnit`）调用 `AclApi.removeSubject(workspaceId, "ORG", unitId)` 删除该单元的 ORG 条目，避免悬挂授权。
- 模块边界：`AclService`（`plugento-kernel`）只依赖 `kernel-api` 中的 `OrgApi`（`ObjectProvider<OrgApi>` 可选注入），由 `plugento-org` 的 `OrgService` 实现 `listEffectiveUnitIds`；不跨模块访问 `org_*` 表。

### 2. 管理端统一查询与判定（仅 ADMIN）

- `GET /api/v1/acl/entries?resourceType=&resourceId=&subjectType=&subjectId=&page=&size=` → `PageResult<AclEntryView>`：按可选条件过滤本工作区 ACL 条目，按 `id DESC` 分页（统一 `PageQuery` 1/10，size ≤100）。`resourceType` / `subjectType` 非法时 400。
- `GET /api/v1/acl/{resourceType}/{resourceId}/check?userId=&permission=` → `{resourceType, resourceId, userId, permission, allowed}`：按 `AclApi.isAllowed`（含组织单元继承、DENY 优先、ADMIN 恒放行、成员角色解析）给出某用户对该资源的有效权限结论，`permission` 默认 `USE`。
- 路径均在 `/api/v1/acl/**` 管理员前缀下（AuthFilter 校验 ADMIN，非管理员 403）；授予/撤销继续审计 `acl.grant` / `acl.revoke`（targetId=`resourceType/resourceId`），审计内容只含资源与主体标识，不含敏感字段。

### 3. 管理端权限治理页（补充落地）

- 管理端「组织管理」分组新增「权限治理」页（路由 `/acl`），直接调用上述 `/api/v1/acl/**` 接口，不新增后端接口：ACL 条目分页 + 条件筛选（资源类型/资源 ID/主体类型/主体 ID）、「授予权限」弹窗（资源类型限定已接入判定的 `agent` / `knowledge_base` / `knowledge_document`，主体 USER/ROLE/ORG，权限默认 `USE`，效果 ALLOW/DENY）、行内撤销（Popconfirm）与「权限判定」弹窗（展示后端返回的允许/拒绝结论）。
- 页面仅管理员可见（与接口一致）；前端不自行复算继承或 DENY 规则，判定结论一律来自 `/check`，避免两套口径。

### 4. 本期不包含

HITL 审批升级（多级/会签/转交/超时、渠道审批推送）、审计导出与合规报表、更多资源类型的接入（工作流/提示词/工具/渠道等管理端资源目前仍由 ADMIN 路径保护）留在 #118 后续推进。

## 后果

- 正面：按组织单元/部门授权即可覆盖整棵子树成员，SCIM 同步的组织结构可直接用于 Agent、知识库等资源的 ACL；管理员可按资源/主体分页检索条目并验证有效权限，排障与审计更直接；无需数据库迁移。
- 代价：每次命中 `ORG` 条目的判定会额外查询用户组织单元并回溯父链（仅在资源存在 ORG 条目时触发，结果按请求内缓存）；组织单元层级移动/成员变更通过下一次请求的实时查询生效，无缓存一致性问题。
- 约束：`ORG` 主体仅指向本工作区组织单元；组织单元删除时一并清理其 ORG 条目；`USER` / `ROLE` 语义与既有行为保持不变。

## 备选方案与否决原因

- 把组织单元成员展开成逐条 `USER` 条目落库：成员变动需同步重算，数据膨胀且易失真；实时继承查询更准确。
- 新建独立权限表：复用 `acl_entries` 与既有判定引擎，避免两套权限模型。
- 仅在下级单元授权、不继承上级：与「按部门授权覆盖部门全员」的企业直觉不符，且组织调整后需批量补条目。

## 参考

- [ADR-0037 会话协作增强与通用 ACL](ADR-0037-session-collaboration-enhancements.md)
- [ADR-0065 知识库 Wiki 与文档级 ACL](ADR-0065-knowledge-wiki-and-document-acl.md)
- [api.md](../api/api.md)
- [security-and-config.md](../operations/security-and-config.md)
