package io.github.xiaou61.plugento.knowledge.persistence;

import java.time.Instant;

public class KnowledgeDocumentRow {
    public Long id;
    public Long workspaceId;
    public Long kbId;
    public String name;
    public String mimeType;
    public Long sizeBytes;
    public String checksumSha256;
    public String storedPath;
    public String status;
    public String errorMessage;
    public Integer chunkCount;
    public Long embeddingProfileId;
    public String embeddingModel;
    public Long sourceId;
    public String externalId;
    public String sourceUrl;
    public Instant sourceUpdatedAt;
    public String tagsJson;
    public String summary;
    public String tocJson;
    public Long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
    public Instant indexedAt;
}
