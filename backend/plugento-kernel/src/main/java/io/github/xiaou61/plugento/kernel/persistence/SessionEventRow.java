package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class SessionEventRow {
    public Long id;
    public Long sessionId;
    public Long runId;
    public Integer seq;
    public String type;
    public String payloadJson;
    public Instant createdAt;
}
