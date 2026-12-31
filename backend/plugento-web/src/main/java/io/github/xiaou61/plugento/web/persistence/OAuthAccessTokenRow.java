package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;

/** OAuth2 访问令牌行（ADR-0085）：只存 SHA-256 哈希与前缀，可吊销、带过期时间。 */
public class OAuthAccessTokenRow {
    public Long id;
    public long clientId;
    public long workspaceId;
    public String tokenPrefix;
    public String tokenHash;
    public String scopesJson;
    /** Token Exchange（RFC 8693）委托链记录：subject/actor/audience 等，JSON；普通 client_credentials 为 null。 */
    public String delegationJson;
    public Instant expiresAt;
    public Instant revokedAt;
    public Instant lastUsedAt;
    public Instant createdAt;
}
