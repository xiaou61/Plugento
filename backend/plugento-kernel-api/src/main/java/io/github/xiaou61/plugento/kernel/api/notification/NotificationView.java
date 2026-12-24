package io.github.xiaou61.plugento.kernel.api.notification;

import java.time.Instant;

/** 站内通知视图（rc.3）：按用户隔离的站内消息，read=true 表示已读。 */
public record NotificationView(long id, String type, String title, String content, Long sessionId, Long eventId,
        Long actorId, boolean read, Instant createdAt) {}
