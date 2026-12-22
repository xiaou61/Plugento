package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端平台设置：功能开关与运行参数的读取、修改与恢复默认。 */
@RestController
@RequestMapping("/api/v1/admin/settings")
public class PlatformSettingsController {

    public record SettingsUpdateRequest(Map<String, Object> values) {}

    public record SettingsResetRequest(List<String> keys) {}

    private final PlatformSettingsApi settingsApi;

    public PlatformSettingsController(PlatformSettingsApi settingsApi) {
        this.settingsApi = settingsApi;
    }

    @GetMapping
    public PlatformSettingsApi.SettingsView get(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return settingsApi.getSettings(user.workspaceId());
    }

    @AuditAction(action = "settings.update", description = "修改平台设置", targetType = "settings")
    @PutMapping
    public PlatformSettingsApi.SettingsView update(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody SettingsUpdateRequest request) {
        return settingsApi.updateSettings(user.workspaceId(), request == null ? null : request.values());
    }

    @AuditAction(action = "settings.update", description = "恢复平台设置默认值", targetType = "settings")
    @PostMapping("/reset")
    public PlatformSettingsApi.SettingsView reset(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) SettingsResetRequest request) {
        return settingsApi.resetSettings(user.workspaceId(), request == null ? null : request.keys());
    }
}
