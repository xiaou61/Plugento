package io.github.xiaou61.plugento.kernel.api.notification;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;

/** 站内通知中心端口（rc.3）：@成员 提及、会话分享等事件按接收人写入站内通知。 */
public interface NotificationApi {

    /** 写入一条站内通知（收件人 userId；type 如 mention / session.shared）。 */
    void notify(long userId, String type, String title, String content, Long sessionId, Long eventId, Long actorId);

    PageResult<NotificationView> list(long userId, PageQuery query);

    long unreadCount(long userId);

    void markRead(long userId, long id);

    void markAllRead(long userId);
}
