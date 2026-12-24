package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.Texts;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.notification.NotificationApi;
import io.github.xiaou61.plugento.kernel.api.notification.NotificationView;
import io.github.xiaou61.plugento.kernel.persistence.NotificationMapper;
import io.github.xiaou61.plugento.kernel.persistence.NotificationRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/** 站内通知中心（rc.3）：纯站内消息，读取/已读状态按用户隔离；写入失败不影响主流程由调用方决定。 */
@Service
public class NotificationService implements NotificationApi {

    private final NotificationMapper mapper;
    private final SessionMapper sessionMapper;

    public NotificationService(NotificationMapper mapper, SessionMapper sessionMapper) {
        this.mapper = mapper;
        this.sessionMapper = sessionMapper;
    }

    @Override
    public void notify(long userId, String type, String title, String content, Long sessionId, Long eventId,
            Long actorId) {
        if (userId <= 0L) {
            return;
        }
        NotificationRow row = new NotificationRow();
        row.workspaceId = resolveWorkspace(userId, sessionId);
        row.userId = userId;
        row.type = Texts.truncate(type == null || type.isBlank() ? "info" : type, 32);
        row.title = Texts.truncate(title == null ? "" : title, 200);
        row.content = Texts.truncate(content == null ? "" : content, 1000);
        row.sessionId = sessionId;
        row.eventId = eventId;
        row.actorId = actorId;
        row.createdAt = Instant.now();
        mapper.insert(row);
    }

    private long resolveWorkspace(long userId, Long sessionId) {
        if (sessionId != null) {
            try {
                Long workspaceId = sessionMapper.findWorkspaceIdById(sessionId);
                if (workspaceId != null && workspaceId > 0L) {
                    return workspaceId;
                }
            } catch (RuntimeException ignored) {
                // 兜底按接收人查询
            }
        }
        try {
            Long workspaceId = sessionMapper.findWorkspaceIdByUserId(userId);
            return workspaceId == null ? 0L : workspaceId;
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    @Override
    public PageResult<NotificationView> list(long userId, PageQuery query) {
        long total = mapper.countByUser(userId);
        List<NotificationView> items = mapper.listByUser(userId, query.size(), query.offset()).stream()
                .map(this::toView)
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public long unreadCount(long userId) {
        return mapper.countUnread(userId);
    }

    @Override
    public void markRead(long userId, long id) {
        NotificationRow row = mapper.findByIdAndUser(id, userId)
                .orElseThrow(() -> new NotFoundException("通知不存在"));
        if (row.readAt == null) {
            mapper.markRead(id, userId, Instant.now());
        }
    }

    @Override
    public void markAllRead(long userId) {
        mapper.markAllRead(userId, Instant.now());
    }

    private NotificationView toView(NotificationRow row) {
        return new NotificationView(row.id, row.type, row.title, row.content, row.sessionId, row.eventId,
                row.actorId, row.readAt != null, row.createdAt);
    }
}
