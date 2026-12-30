package io.github.xiaou61.plugento.web.persistence;

import java.time.Instant;

/** 网页嵌入应用行（ADR-0085）：public_key 公开可嵌入，allowed_origins_json 为空表示仅允许同源。 */
public class EmbedAppRow {
    public Long id;
    public long workspaceId;
    public String name;
    public String publicKey;
    public long agentProfileId;
    public String title;
    public String allowedOriginsJson;
    public Boolean enabled;
    public long createdBy;
    public Instant createdAt;
    public Instant updatedAt;
}
