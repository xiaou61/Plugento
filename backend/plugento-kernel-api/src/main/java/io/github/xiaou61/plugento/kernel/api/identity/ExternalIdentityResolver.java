package io.github.xiaou61.plugento.kernel.api.identity;

/** 外部身份（企业微信 userid 等）到本地工作区成员的解析/自动开通端口（由账号模块实现）。 */
public interface ExternalIdentityResolver {

    record ResolvedUser(long userId, String username, String displayName, String role, long workspaceId) {}

    ResolvedUser resolve(long workspaceId, String providerKind, String issuer, String subject,
            String email, String displayName, String usernameHint, boolean autoProvision);
}
