package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.admin.ExtensionView;
import io.github.xiaou61.plugento.kernel.api.admin.PluginDraftApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端插件草稿生成：受控模板预览与安装（走现有 /api/v1/extensions/install 同一校验链路）。 */
@RestController
@RequestMapping("/api/v1/extensions/drafts")
public class PluginDraftController {

    private final ObjectProvider<PluginDraftApi> draftApi;

    public PluginDraftController(ObjectProvider<PluginDraftApi> draftApi) {
        this.draftApi = draftApi;
    }

    @AuditAction(action = "extension.draft.preview", description = "预览插件草稿", targetType = "extension")
    @PostMapping("/preview")
    public PluginDraftApi.DraftPreview preview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody PluginDraftApi.DraftInput input) {
        return api().preview(user.workspaceId(), input);
    }

    @AuditAction(action = "extension.draft.install", description = "生成并安装插件草稿", targetType = "extension")
    @PostMapping("/install")
    public ExtensionView install(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody PluginDraftApi.DraftInput input,
            HttpServletRequest http) {
        ExtensionView view = api().install(user.workspaceId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, view.id());
        return view;
    }

    private PluginDraftApi api() {
        PluginDraftApi api = draftApi.getIfAvailable();
        if (api == null) {
            throw new IllegalArgumentException("插件草稿服务未启用");
        }
        return api;
    }
}
