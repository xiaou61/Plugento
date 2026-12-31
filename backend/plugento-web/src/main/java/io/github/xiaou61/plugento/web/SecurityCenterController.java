package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.agentic.AgenticSecurityApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import io.github.xiaou61.plugento.kernel.api.knowledge.MemoryApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端安全事件中心（ADR-0103 / OWASP Agentic Top 10 2026）：
 * ASI 概览与事件分页/处理、MCP/插件工具指纹复核、共享记忆变更复核与红队评测集导入。
 */
@RestController
@RequestMapping("/api/v1/admin/security")
public class SecurityCenterController {

    public record AckInput(String status) {}

    public record RedTeamImportInput(Long agentProfileId) {}

    private final AgenticSecurityApi securityApi;
    private final ObjectProvider<MemoryApi> memoryApi;
    private final ObjectProvider<EvalApi> evalApi;
    private final PlatformSettingsApi settingsApi;

    public SecurityCenterController(AgenticSecurityApi securityApi, ObjectProvider<MemoryApi> memoryApi,
            ObjectProvider<EvalApi> evalApi, PlatformSettingsApi settingsApi) {
        this.securityApi = securityApi;
        this.memoryApi = memoryApi;
        this.evalApi = evalApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/overview")
    public AgenticSecurityApi.OverviewView overview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return securityApi.overview(user.workspaceId());
    }

    @GetMapping("/events")
    public PageResult<AgenticSecurityApi.EventView> listEvents(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String asi,
            @RequestParam(required = false) String eventType,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return securityApi.listEvents(user.workspaceId(), asi, eventType, severity, status, new PageQuery(page, size));
    }

    @AuditAction(action = "security.event.ack", description = "处理安全事件", targetType = "security-event")
    @PostMapping("/events/{id}/ack")
    public AgenticSecurityApi.EventView ackEvent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) AckInput input,
            HttpServletRequest http) {
        AgenticSecurityApi.EventView view = securityApi.ackEvent(user.workspaceId(), user.userId(), id,
                input == null || input.status() == null ? "ACKED" : input.status());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @GetMapping("/tools")
    public PageResult<AgenticSecurityApi.ToolFingerprintView> listToolFingerprints(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return securityApi.listToolFingerprints(user.workspaceId(), status, new PageQuery(page, size));
    }

    @AuditAction(action = "security.tool.refresh", description = "刷新工具指纹", targetType = "tool-fingerprint")
    @PostMapping("/tools/refresh")
    public Map<String, Object> refreshToolFingerprints(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        int refreshed = securityApi.refreshToolFingerprints(user.workspaceId());
        return Map.of("refreshed", refreshed);
    }

    @AuditAction(action = "security.tool.approve", description = "复核通过工具指纹变更", targetType = "tool-fingerprint")
    @PostMapping("/tools/{id}/approve")
    public AgenticSecurityApi.ToolFingerprintView approveToolFingerprint(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgenticSecurityApi.ToolFingerprintView view = securityApi.approveToolFingerprint(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "security.tool.reject", description = "拒绝工具指纹变更", targetType = "tool-fingerprint")
    @PostMapping("/tools/{id}/reject")
    public AgenticSecurityApi.ToolFingerprintView rejectToolFingerprint(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgenticSecurityApi.ToolFingerprintView view = securityApi.rejectToolFingerprint(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @GetMapping("/memory-reviews")
    public PageResult<MemoryApi.ReviewView> listMemoryReviews(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String state,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return memoryApi(user.workspaceId()).listReviews(user.workspaceId(), state, new PageQuery(page, size));
    }

    @AuditAction(action = "security.memory-review.approve", description = "复核通过共享记忆变更", targetType = "memory-review")
    @PostMapping("/memory-reviews/{id}/approve")
    public MemoryApi.ReviewView approveMemoryReview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        MemoryApi.ReviewView view = memoryApi(user.workspaceId()).approveReview(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "security.memory-review.reject", description = "复核拒绝共享记忆变更", targetType = "memory-review")
    @PostMapping("/memory-reviews/{id}/reject")
    public MemoryApi.ReviewView rejectMemoryReview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        MemoryApi.ReviewView view = memoryApi(user.workspaceId()).rejectReview(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "security.redteam.import", description = "导入安全红队评测集", targetType = "eval-dataset")
    @PostMapping("/redteam/import")
    public EvalApi.DatasetView importRedTeamBaseline(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody(required = false) RedTeamImportInput input,
            HttpServletRequest http) {
        EvalApi api = evalApi(user.workspaceId());
        EvalApi.DatasetView view = api.importSecurityBaseline(user.workspaceId(), user.userId(),
                input == null ? null : input.agentProfileId());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    private MemoryApi memoryApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "knowledge")) {
            throw new NotFoundException("记忆模块未启用");
        }
        MemoryApi api = memoryApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("记忆模块未启用");
        }
        return api;
    }

    private EvalApi evalApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "eval")) {
            throw new NotFoundException("Agent 评测中心模块未启用");
        }
        EvalApi api = evalApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("Agent 评测中心模块未启用");
        }
        return api;
    }
}
