package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 通用后台任务台账行（background_jobs，ADR-0091）。 */
public class BackgroundJobRow {
    public Long id;
    public Long workspaceId;
    public String jobType;
    public String name;
    public String idempotencyKey;
    public String payloadJson;
    public String status;
    public Integer attempts;
    public Integer maxAttempts;
    public String lastError;
    public Instant nextRetryAt;
    public Instant startedAt;
    public Instant finishedAt;
    public Instant createdAt;
    public Instant updatedAt;
}
