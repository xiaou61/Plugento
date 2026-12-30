package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.OutboundWebhookApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 出站 Webhook 管理接口（ADR-0070，/api/v1/admin 前缀在 AuthFilter 管理员路径内）。 */
@RestController
@RequestMapping("/api/v1/admin/outbound-webhooks")
public class OutboundWebhookController {

    private final OutboundWebhookApi api;

    public OutboundWebhookController(OutboundWebhookApi api) {
        this.api = api;
    }

    @GetMapping
    public PageResult<OutboundWebhookApi.OutboundWebhookView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api.list(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "outbound-webhook.create", description = "新建出站 Webhook", targetType = "outbound-webhook")
    @PostMapping
    public OutboundWebhookApi.OutboundWebhookCreated create(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) OutboundWebhookApi.OutboundWebhookInput input,
            HttpServletRequest http) {
        OutboundWebhookApi.OutboundWebhookCreated created = api.create(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(created.webhook().id()));
        return created;
    }

    @AuditAction(action = "outbound-webhook.update", description = "修改出站 Webhook", targetType = "outbound-webhook")
    @PatchMapping("/{id}")
    public OutboundWebhookApi.OutboundWebhookView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) OutboundWebhookApi.OutboundWebhookInput input,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return api.update(user.workspaceId(), id, input);
    }

    @AuditAction(action = "outbound-webhook.delete", description = "删除出站 Webhook", targetType = "outbound-webhook")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        api.delete(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "outbound-webhook.test", description = "发送出站 Webhook 测试事件", targetType = "outbound-webhook")
    @PostMapping("/{id}/test")
    public OutboundWebhookApi.DeliveryView test(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return api.test(user.workspaceId(), id);
    }

    @GetMapping("/{id}/deliveries")
    public PageResult<OutboundWebhookApi.DeliveryView> deliveries(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api.listDeliveries(user.workspaceId(), id, new PageQuery(page, size));
    }
}
