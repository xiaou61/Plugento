package io.github.xiaou61.plugento.account.api;

import java.time.Instant;
import java.util.List;

/** 个人访问令牌（PAT，开放平台 API 调用，ADR-0068）：`pat_` 前缀、哈希存储、scope 与有效期。 */
public interface PersonalAccessTokenApi {

    record TokenCreated(long id, String name, String tokenPrefix, String token, List<String> scopes,
            Instant expiresAt, Instant createdAt) {}

    record TokenView(long id, String name, String tokenPrefix, List<String> scopes, boolean enabled,
            Instant lastUsedAt, Instant expiresAt, Instant createdAt) {}

    /** 令牌鉴权结果：按令牌所属用户的工作区与角色生效，scopes 决定只读/写入范围。 */
    record TokenAuthentication(long tokenId, AuthenticatedUser user, List<String> scopes) {}

    TokenCreated create(long workspaceId, long actorId, String name, List<String> scopes, Instant expiresAt);

    List<TokenView> list(long workspaceId, long userId);

    void revoke(long workspaceId, long tokenId, long actorId, boolean admin);

    TokenAuthentication authenticate(String token);
}
