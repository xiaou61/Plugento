package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 会话公开分享链接行（session_share_links；token 只存 SHA-256 哈希与前缀）。 */
public class SessionShareLinkRow {
    public Long id;
    public Long workspaceId;
    public Long sessionId;
    public String tokenHash;
    public String tokenPrefix;
    public Long createdBy;
    public Instant expiresAt;
    public Instant revokedAt;
    public Instant createdAt;
}
