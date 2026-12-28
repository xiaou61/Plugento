# ADR-0047 · 组织治理：组织单元、SCIM 2.0 入站目录同步与组织级策略模板

- 状态：Accepted（2026-12-28 落地，目标版本 `0.0.1-rc.4`，默认关闭）
- 日期：2026-12-28
- 相关：[product/overview.md](../product/overview.md)、[architecture/data-model.md](../architecture/data-model.md)、[api/api.md](../api/api.md)、[operations/security-and-config.md](../operations/security-and-config.md)、[ADR-0023](ADR-0023-platform-runtime-settings.md)

## 背景

企业采购场景需要组织结构和 IdP 目录同步，以及把一组成员/策略设置按模板统一下发。R4-10 首期聚焦：组织单元树 + SCIM 2.0 入站 Users/Groups + 把白名单平台设置打包为策略模板一键应用到工作区；多租户隔离与组织架构出站同步留后续。

## 决策

1. 新增可选模块 `plugento-org`（依赖 `common`、`kernel-api`、`account`；`OrgApi` 放在 kernel-api），`PlatformModule` 能力 `org`、`featureKey=features.org`（默认关闭），管理端新增「组织治理」页（组织管理分组）。
2. 数据表（统一迁移 `V20261228090000__rc4_extended_modules.sql`）：`org_units`（workspace_id + external_id 唯一、parent_id）、`org_unit_members`、`org_scim_tokens`（只存 SHA-256 哈希与前缀，创建时一次性返回明文 `scim_...` 令牌）、`org_policy_templates`（settings_json）。
3. SCIM 2.0 入站端点 `/api/v1/scim/v2/Users` 与 `/Groups`（GET/POST/PUT/DELETE，Bearer SCIM 令牌鉴权，绕过浏览器 Cookie/CSRF）；Users 通过 `ExternalIdentityResolver`（providerKind=`scim`、issuer=`scim:{workspaceId}`）自动开通/复用成员并更新显示名与 `ACTIVE/DISABLED` 状态；Groups 映射为组织单元与成员关系；filter 仅支持 `field eq "value"`（userName/displayName/externalId）。
4. AccountApi 增加 `MemberDetail` 详情/列表/更新（显示名与启停）方法，供组织模块通过 `.api.` 端口同步账号，不改 users 表结构。
5. 策略模板保存白名单平台设置键值（bool/int），应用时调用 `PlatformSettingsApi.updateSettings` 统一校验与审计 `settings.update`；不引入第二套配置存储。

## 后果

- 正面：零外部依赖即可由任意支持 SCIM 2.0 的 IdP 推动目录；令牌只存哈希；策略模板复用平台设置白名单与审计；默认关闭。
- 代价：SCIM 仅覆盖基础 Users/Groups 字段与 PUT 全量更新，不支持 PATCH 局部操作、过滤分页高级语法；组织单元与策略模板为工作区级，跨租户治理未做。

## 参考

- 实现：`backend/plugento-org/`、`backend/plugento-web/.../OrgController.java`、`ScimController.java`、`frontend/apps/admin/src/features/org/`
- 测试：`OrgIntegrationTest`
