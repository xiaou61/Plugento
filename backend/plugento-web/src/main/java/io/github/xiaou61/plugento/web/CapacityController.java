package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.CapacityApi;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端工作区容量与背压状态接口（ADR-0098）。 */
@RestController
@RequestMapping("/api/v1/admin/capacity")
public class CapacityController {

    private final CapacityApi capacityApi;

    public CapacityController(CapacityApi capacityApi) {
        this.capacityApi = capacityApi;
    }

    @GetMapping("/status")
    public CapacityApi.WorkspaceCapacityView status(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return capacityApi.status(user.workspaceId());
    }
}
