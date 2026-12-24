package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** 站内通知行（notifications）。 */
public class NotificationRow {
    public Long id;
    public Long workspaceId;
    public Long userId;
    public String type;
    public String title;
    public String content;
    public Long sessionId;
    public Long eventId;
    public Long actorId;
    public Instant readAt;
    public Instant createdAt;
}
