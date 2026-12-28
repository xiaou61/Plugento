package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.org.OrgApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端组织治理接口：组织单元、SCIM 令牌与组织级策略模板（features.org 关闭时 404）。 */
@RestController
@RequestMapping("/api/v1/admin/org")
public class OrgController {

    public record UnitMemberRequest(Long userId) {}

    private final ObjectProvider<OrgApi> orgApi;
    private final PlatformSettingsApi settingsApi;

    public OrgController(ObjectProvider<OrgApi> orgApi, PlatformSettingsApi settingsApi) {
        this.orgApi = orgApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/units")
    public List<OrgApi.OrgUnitView> listUnits(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listUnits(user.workspaceId());
    }

    @AuditAction(action = "org.unit.create", description = "新建组织单元", targetType = "org-unit")
    @PostMapping("/units")
    public OrgApi.OrgUnitView createUnit(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody OrgApi.OrgUnitInput input,
            HttpServletRequest http) {
        OrgApi.OrgUnitView view = api(user.workspaceId()).createUnit(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "org.unit.update", description = "修改组织单元", targetType = "org-unit")
    @PutMapping("/units/{id}")
    public OrgApi.OrgUnitView updateUnit(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody OrgApi.OrgUnitInput input,
            HttpServletRequest http) {
        OrgApi.OrgUnitView view = api(user.workspaceId()).updateUnit(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "org.unit.delete", description = "删除组织单元", targetType = "org-unit")
    @DeleteMapping("/units/{id}")
    public ResponseEntity<Void> deleteUnit(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteUnit(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/units/{id}/members")
    public List<Long> listUnitMembers(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).listUnitMemberIds(user.workspaceId(), id);
    }

    @AuditAction(action = "org.unit.member.add", description = "添加组织单元成员", targetType = "org-unit")
    @PostMapping("/units/{id}/members")
    public ResponseEntity<Void> addUnitMember(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody UnitMemberRequest request,
            HttpServletRequest http) {
        if (request == null || request.userId() == null) {
            throw new IllegalArgumentException("userId 不能为空");
        }
        api(user.workspaceId()).addUnitMember(user.workspaceId(), id, request.userId());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "org.unit.member.remove", description = "移除组织单元成员", targetType = "org-unit")
    @DeleteMapping("/units/{id}/members/{userId}")
    public ResponseEntity<Void> removeUnitMember(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable long userId,
            HttpServletRequest http) {
        api(user.workspaceId()).removeUnitMember(user.workspaceId(), id, userId);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/scim-tokens")
    public List<OrgApi.ScimTokenView> listScimTokens(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listScimTokens(user.workspaceId());
    }

    @AuditAction(action = "org.scim-token.create", description = "创建 SCIM 同步令牌", targetType = "scim-token")
    @PostMapping("/scim-tokens")
    public OrgApi.ScimTokenCreated createScimToken(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody OrgApi.ScimTokenInput input,
            HttpServletRequest http) {
        OrgApi.ScimTokenCreated created = api(user.workspaceId()).createScimToken(user.workspaceId(),
                user.userId(), input == null ? null : input.name());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(created.token().id()));
        return created;
    }

    @AuditAction(action = "org.scim-token.delete", description = "删除 SCIM 同步令牌", targetType = "scim-token")
    @DeleteMapping("/scim-tokens/{id}")
    public ResponseEntity<Void> deleteScimToken(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteScimToken(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/policy-templates")
    public List<OrgApi.PolicyTemplateView> listPolicyTemplates(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listPolicyTemplates(user.workspaceId());
    }

    @AuditAction(action = "org.policy.create", description = "新建组织策略模板", targetType = "org-policy")
    @PostMapping("/policy-templates")
    public OrgApi.PolicyTemplateView createPolicyTemplate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody OrgApi.PolicyTemplateInput input,
            HttpServletRequest http) {
        OrgApi.PolicyTemplateView view = api(user.workspaceId()).createPolicyTemplate(user.workspaceId(),
                user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "org.policy.update", description = "修改组织策略模板", targetType = "org-policy")
    @PutMapping("/policy-templates/{id}")
    public OrgApi.PolicyTemplateView updatePolicyTemplate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody OrgApi.PolicyTemplateInput input,
            HttpServletRequest http) {
        OrgApi.PolicyTemplateView view = api(user.workspaceId()).updatePolicyTemplate(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "org.policy.delete", description = "删除组织策略模板", targetType = "org-policy")
    @DeleteMapping("/policy-templates/{id}")
    public ResponseEntity<Void> deletePolicyTemplate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deletePolicyTemplate(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "org.policy.apply", description = "应用组织策略模板到当前工作区", targetType = "org-policy")
    @PostMapping("/policy-templates/{id}/apply")
    public Map<String, Object> applyPolicyTemplate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        int applied = api(user.workspaceId()).applyPolicyTemplate(user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return Map.of("applied", applied);
    }

    private OrgApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "org")) {
            throw new NotFoundException("组织治理模块未启用");
        }
        OrgApi api = orgApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("组织治理模块未启用");
        }
        return api;
    }
}
