package io.github.xiaou61.plugento.account.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 企业身份联合（OIDC / 企业微信网页授权）登录与管理端口。 */
public interface SsoApi {

    record PublicProvider(String key, String kind, String name) {}

    record ProviderView(
            long id,
            String key,
            String kind,
            String name,
            boolean enabled,
            Map<String, Object> config,
            boolean hasSecret,
            Instant createdAt,
            Instant updatedAt) {}

    record ProviderInput(
            String key,
            String kind,
            String name,
            Boolean enabled,
            Map<String, Object> config,
            String secret) {}

    record CallbackResult(SessionLogin session, String returnTo) {}

    List<PublicProvider> listLoginProviders();

    /** 生成 IdP 授权跳转地址，并登记一次性 state（含 PKCE verifier 与回跳路径）。 */
    String buildAuthorizeUrl(String key, String returnTo, String redirectUri);

    /** 回调换取身份、映射/开通本地成员并签发与本地登录一致的不透明会话。 */
    CallbackResult completeLogin(String key, String code, String state, String ip, String userAgent);

    /** 渠道等非登录场景：按外部身份解析或开通工作区成员（角色 MEMBER），返回本地用户。 */
    UserView ensureExternalUser(long workspaceId, String providerKind, String issuer, String subject,
            String email, String displayName, String usernameHint, boolean autoProvision);

    List<ProviderView> listProviders(long workspaceId);

    ProviderView createProvider(long workspaceId, long actorId, ProviderInput input);

    ProviderView updateProvider(long workspaceId, long id, ProviderInput input);

    void deleteProvider(long workspaceId, long id);
}
