package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 主动推送投递记录（ADR-0079，仅 ADMIN；/api/v1/admin 前缀在 AuthFilter 管理员路径内）。 */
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
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api.list(user.workspaceId(), status, new PageQuery(page, size));
    }
}
