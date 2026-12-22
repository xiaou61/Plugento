package io.github.xiaou61.plugento.account.internal.persistence;

import java.time.Instant;

public class SsoProviderRow {
    public Long id;
    public Long workspaceId;
    public String providerKey;
    public String kind;
    public String name;
    public Boolean enabled;
    public String configJson;
    public String secretEnc;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
