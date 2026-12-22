package io.github.xiaou61.plugento.account.internal.persistence;

import java.time.Instant;

public class SsoLoginStateRow {
    public String stateHash;
    public Long providerId;
    public String returnTo;
    public String redirectUri;
    public String codeVerifier;
    public Instant expiresAt;
    public Instant createdAt;
}
