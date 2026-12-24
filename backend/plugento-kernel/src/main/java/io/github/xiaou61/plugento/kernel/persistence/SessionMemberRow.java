package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 会话共享成员行（Owner 不入表，见 ADR-0034）。 */
public class SessionMemberRow {
    public Long id;
    public Long sessionId;
    public Long userId;
    public String role;
    public Long invitedBy;
    public Instant createdAt;
    public Instant updatedAt;
    /** 查询附带：成员显示名（users.display_name） */
    public String displayName;
}
