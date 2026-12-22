package io.github.xiaou61.plugento.kernel.api.identity;

/** 企业微信应用凭据提供端口：渠道模块按 providerId 读取企业微信登录配置中的 corpId/agentId/secret/apiBase。 */
public interface WeComCredentialProvider {

    record Credentials(String corpId, String agentId, String apiBase, String secret, boolean autoProvision) {}

    Credentials wecomCredentials(long providerId, long workspaceId);
}
