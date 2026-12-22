package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class EmbeddingProfileRow {
    public Long id;
    public Long workspaceId;
    public String name;
    public String providerKind;
    public String baseUrl;
    public String model;
    public Integer dimensions;
    public String apiKeyEnc;
    public Boolean isDefault;
    public Boolean enabled;
    public Instant createdAt;
    public Instant updatedAt;
}
