package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 应用包导出/导入（ADR-0076，仅 ADMIN；/api/v1/admin 前缀在 AuthFilter 管理员路径内）。 */
@RestController
@RequestMapping("/api/v1/admin/app-packages")
public class AppPackageController {

    private final AppPackageService service;

    public AppPackageController(AppPackageService service) {
        this.service = service;
    }

    /** 导出 Agent（含提示词模板内容）与只引用该 Agent 的工作流定义为可移植 JSON 应用包。 */
    @AuditAction(action = "app-package.export", description = "导出应用包", targetType = "app-package")
    @GetMapping("/{agentProfileId}/export")
    public AppPackageService.AppPackage exportPackage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long agentProfileId,
            HttpServletRequest http) {
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(agentProfileId));
        return service.exportPackage(user.workspaceId(), agentProfileId);
    }

    /** 导入应用包：复用/创建提示词模板，新建 Agent 与工作流（审批人列表清空、模型配置使用默认）。 */
    @AuditAction(action = "app-package.import", description = "导入应用包", targetType = "app-package")
    @PostMapping("/import")
    public AppPackageService.ImportResult importPackage(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) AppPackageService.AppPackage pkg,
            HttpServletRequest http) {
        AppPackageService.ImportResult result = service.importPackage(user.workspaceId(), user.userId(), pkg);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(result.agent().id()));
        return result;
    }
}
