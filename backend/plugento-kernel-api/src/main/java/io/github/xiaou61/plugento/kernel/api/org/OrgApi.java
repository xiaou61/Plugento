package io.github.xiaou61.plugento.kernel.api.org;

import java.time.Instant;
import java.util.List;

/** 组织治理（可选模块 plugento-org）：组织单元、SCIM 2.0 入站目录同步与组织级策略模板。 */
public interface OrgApi {

    record OrgUnitView(long id, String externalId, String name, Long parentId, int memberCount,
            Instant createdAt, Instant updatedAt) {}

    record OrgUnitInput(String externalId, String name, Long parentId) {}

    record ScimTokenView(long id, String name, String tokenPrefix, boolean enabled, Instant lastUsedAt,
            Instant createdAt) {}

    record ScimTokenCreated(ScimTokenView token, String rawToken) {}

    record ScimTokenInput(String name) {}

    record PolicyTemplateView(long id, String name, String description, String settingsJson,
            Instant createdAt, Instant updatedAt) {}

    record PolicyTemplateInput(String name, String description, String settingsJson) {}

    record ScimUser(long id, String userName, String displayName, boolean active) {}

    record ScimUserInput(String userName, String displayName, Boolean active) {}

    record ScimGroup(long id, String externalId, String displayName, List<Long> memberIds) {}

    record ScimGroupInput(String externalId, String displayName, List<Long> memberIds) {}

    record ScimUserList(int startIndex, int totalResults, List<ScimUser> resources) {}

    record ScimGroupList(int startIndex, int totalResults, List<ScimGroup> resources) {}

    // ---------- 管理端 ----------

    List<OrgUnitView> listUnits(long workspaceId);

    OrgUnitView createUnit(long workspaceId, long actorId, OrgUnitInput input);

    OrgUnitView updateUnit(long workspaceId, long id, OrgUnitInput input);

    void deleteUnit(long workspaceId, long id);

    void addUnitMember(long workspaceId, long unitId, long userId);

    void removeUnitMember(long workspaceId, long unitId, long userId);

    List<Long> listUnitMemberIds(long workspaceId, long unitId);

    /** 用户直属组织单元及其全部上级单元 ID（用于 ACL 的 ORG 主体继承：上级单元授权对下级成员生效）。 */
    List<Long> listEffectiveUnitIds(long workspaceId, long userId);

    List<ScimTokenView> listScimTokens(long workspaceId);

    ScimTokenCreated createScimToken(long workspaceId, long actorId, String name);

    void deleteScimToken(long workspaceId, long id);

    List<PolicyTemplateView> listPolicyTemplates(long workspaceId);

    PolicyTemplateView createPolicyTemplate(long workspaceId, long actorId, PolicyTemplateInput input);

    PolicyTemplateView updatePolicyTemplate(long workspaceId, long id, PolicyTemplateInput input);

    void deletePolicyTemplate(long workspaceId, long id);

    /** 将模板中的设置项应用到当前工作区，返回应用的设置项数量。 */
    int applyPolicyTemplate(long workspaceId, long actorId, long id);

    // ---------- SCIM 2.0 入站 ----------

    long authenticateScimToken(String rawToken);

    ScimUserList scimListUsers(long workspaceId, String filter, int startIndex, int count);

    ScimUser scimGetUser(long workspaceId, long userId);

    ScimUser scimCreateUser(long workspaceId, ScimUserInput input);

    ScimUser scimUpdateUser(long workspaceId, long userId, ScimUserInput input);

    void scimDeleteUser(long workspaceId, long userId);

    ScimGroupList scimListGroups(long workspaceId, String filter, int startIndex, int count);

    ScimGroup scimGetGroup(long workspaceId, long groupId);

    ScimGroup scimCreateGroup(long workspaceId, ScimGroupInput input);

    ScimGroup scimUpdateGroup(long workspaceId, long groupId, ScimGroupInput input);

    void scimDeleteGroup(long workspaceId, long groupId);
}
