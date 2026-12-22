package io.github.xiaou61.plugento.account.internal.persistence;

import java.time.Instant;

public class ExternalIdentityRow {
    public Long id;
    public String providerKind;
    public String issuer;
    public String subject;
    public Long userId;
    public String email;
    public String displayName;
    public Instant createdAt;
    public Instant lastLoginAt;
}
