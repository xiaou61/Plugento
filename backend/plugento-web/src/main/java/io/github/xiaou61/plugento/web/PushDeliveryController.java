package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 主动推送投递记录（ADR-0081，仅 ADMIN；/api/v1/admin 前缀在 AuthFilter 管理员路径内）。 */
@RestController
@RequestMapping("/api/v1/admin/push-deliveries")
public class PushDeliveryController {

    private final PushDeliveryApi api;

    public PushDeliveryController(PushDeliveryApi api) {
        this.api = api;
    }

    @GetMapping
    public PageResult<PushDeliveryApi.PushDeliveryView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) Long sourceId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api.list(user.workspaceId(), status, sourceType, sourceId, new PageQuery(page, size));
    }

    /** 手动重投：按原投递内容新建一条投递记录并同步返回结果（仍按配置重试）。 */
    @AuditAction(action = "push-delivery.retry", description = "重试主动推送投递", targetType = "push-delivery")
    @PostMapping("/{id}/retry")
    public PushDeliveryApi.PushDeliveryView retry(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return api.retry(user.workspaceId(), id);
    }
}
