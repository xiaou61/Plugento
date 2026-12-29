package io.github.xiaou61.plugento.account.internal.persistence;

import java.time.Instant;

public class PersonalAccessTokenRow {
    public Long id;
    public long workspaceId;
    public long userId;
    public String name;
    public String tokenPrefix;
    public String tokenHash;
    public String scopesJson;
    public Boolean enabled;
    public Instant expiresAt;
    public Instant lastUsedAt;
    public Instant createdAt;
}
