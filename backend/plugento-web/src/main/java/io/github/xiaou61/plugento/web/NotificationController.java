package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.notification.NotificationApi;
import io.github.xiaou61.plugento.kernel.api.notification.NotificationView;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 站内通知中心接口（rc.3）：按当前登录用户隔离；已读回执为纯展示状态，不写审计。 */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    public record UnreadCount(long count) {}

    private final NotificationApi notificationApi;

    public NotificationController(NotificationApi notificationApi) {
        this.notificationApi = notificationApi;
    }

    @GetMapping
    public PageResult<NotificationView> list(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return notificationApi.list(user.userId(), PageQuery.of(page, size));
    }

    @GetMapping("/unread-count")
    public UnreadCount unreadCount(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return new UnreadCount(notificationApi.unreadCount(user.userId()));
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        notificationApi.markRead(user.userId(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/read-all")
    public ResponseEntity<Void> markAllRead(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        notificationApi.markAllRead(user.userId());
        return ResponseEntity.noContent().build();
    }
}
