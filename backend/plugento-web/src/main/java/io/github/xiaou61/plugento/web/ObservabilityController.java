package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端运行追踪与实时监控大盘接口（features.observability 关闭时 404）。 */
@RestController
@RequestMapping("/api/v1/admin")
public class ObservabilityController {

    private final ObjectProvider<ObservabilityApi> observabilityApi;
    private final PlatformSettingsApi settingsApi;

    public ObservabilityController(ObjectProvider<ObservabilityApi> observabilityApi,
            PlatformSettingsApi settingsApi) {
        this.observabilityApi = observabilityApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/runs/{runId}/trace")
    public ObservabilityApi.RunTraceView trace(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long runId) {
        return api(user.workspaceId()).trace(user.workspaceId(), runId);
    }

    @GetMapping("/runs/{runId}/steps")
    public List<ObservabilityApi.RunStepView> steps(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long runId) {
        return api(user.workspaceId()).steps(user.workspaceId(), runId);
    }

    @GetMapping("/observability/overview")
    public ObservabilityApi.OverviewView overview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "15") int window) {
        return api(user.workspaceId()).overview(user.workspaceId(), window);
    }

    private ObservabilityApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "observability")) {
            throw new NotFoundException("运行监控与可观测模块未启用");
        }
        ObservabilityApi api = observabilityApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("运行监控与可观测模块未启用");
        }
        return api;
    }
}
