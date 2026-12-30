package io.github.xiaou61.plugento.account.api;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.util.List;

/** 账号与认证端口（Web 层只依赖这个接口）；浏览器会话使用服务端不透明会话 + HttpOnly Cookie。 */
public interface AccountApi {

    SessionLogin login(String username, String password, String ip, String userAgent);

    void logout(String sessionToken);

    UserView me(AuthenticatedUser principal);

    AuthenticatedUser authenticate(String sessionToken);

    PageResult<UserView> listMembers(long workspaceId, PageQuery query);

    /**
     * 本工作区成员目录（rc.3，登录成员可用）：只含 ACTIVE 成员，keyword 匹配显示名/用户名（空取前 N），
     * 默认上限 20、最大 50；调用方只对外暴露 id/displayName。
     */
    List<UserView> searchDirectory(long workspaceId, String keyword, int limit);

    /** 全工作区成员目录（rc.3 跨工作区协作）：跨工作区匹配 ACTIVE 用户的显示名/用户名，只含 id/displayName 语义。 */
    List<UserView> searchAllDirectory(String keyword, int limit);

    UserView createMember(long workspaceId, String username, String password, String displayName, String role);

    void deleteMember(long workspaceId, long userId);

    /** 管理端/SCIM 目录同步使用的成员详情（含账号启停状态）。 */
    record MemberDetail(long userId, String username, String displayName, String role, String status) {}

    /** 外部身份（IM/SSO 提供商 subject 与邮箱），用于审批通知等渠道触达（ADR-0086）。 */
    record ExternalIdentityView(String providerKind, String issuer, String subject, String email) {}

    /** 成员联系方式视图：email 取外部身份邮箱（如有），externalIdentities 用于映射 IM 渠道外部用户 ID。 */
    record MemberContact(long userId, String username, String displayName, String email,
            List<ExternalIdentityView> externalIdentities) {
        public MemberContact {
            externalIdentities = externalIdentities == null ? List.of() : List.copyOf(externalIdentities);
        }
    }

    MemberContact getMemberContact(long workspaceId, long userId);

    List<MemberDetail> listMemberDetails(long workspaceId);

    MemberDetail getMemberDetail(long workspaceId, long userId);

    /** 更新成员显示名与启停状态（status: ACTIVE / DISABLED）。 */
    MemberDetail updateMemberDetail(long workspaceId, long userId, String displayName, boolean active);
}
