package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import jakarta.servlet.http.HttpServletRequest;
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
 * 工作流人工审批接口（ADR-0074）：登录成员可用，授权由 WorkflowService 按审批步骤的待审批人列表判定
 * （未指定审批人的步骤仅 ADMIN 可审批；指定审批人时仅列表内成员可审批/转交）。工作流模块未启用时 404。
 */
@RestController
@RequestMapping("/api/v1/workflow-approvals")
public class WorkflowApprovalController {

    public record DecisionRequest(Boolean approve, String comment) {}

    public record TransferRequest(Long toUserId, String comment) {}

    private final ObjectProvider<WorkflowApi> workflowApi;
    private final PlatformSettingsApi settingsApi;

    public WorkflowApprovalController(ObjectProvider<WorkflowApi> workflowApi, PlatformSettingsApi settingsApi) {
        this.workflowApi = workflowApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/pending")
    public PageResult<WorkflowApi.WorkflowRunView> pending(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listPendingApprovals(user.workspaceId(), user.userId(),
                new PageQuery(page, size));
    }

    @AuditAction(action = "workflow.run.decide", description = "审批工作流步骤", targetType = "workflow-run")
    @PostMapping("/{runId}/steps/{stepIndex}/decision")
    public WorkflowApi.WorkflowRunView decideStep(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long runId,
            @PathVariable int stepIndex,
            @RequestBody(required = false) DecisionRequest request,
            HttpServletRequest http) {
        if (request == null || request.approve() == null) {
            throw new IllegalArgumentException("approve 不能为空");
        }
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).decideStep(user.workspaceId(), user.userId(),
                runId, stepIndex, request.approve(), request.comment());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(runId));
        return run;
    }

    @AuditAction(action = "workflow.run.transfer", description = "转交工作流审批", targetType = "workflow-run")
    @PostMapping("/{runId}/steps/{stepIndex}/transfer")
    public WorkflowApi.WorkflowRunView transferStep(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long runId,
            @PathVariable int stepIndex,
            @RequestBody(required = false) TransferRequest request,
            HttpServletRequest http) {
        if (request == null || request.toUserId() == null) {
            throw new IllegalArgumentException("toUserId 不能为空");
        }
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).transferStep(user.workspaceId(), user.userId(),
                runId, stepIndex, request.toUserId(), request.comment());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(runId));
        return run;
    }

    private WorkflowApi api(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
            throw new NotFoundException("工作流模块未启用");
        }
        WorkflowApi api = workflowApi.getIfAvailable();
        if (api == null) {
            throw new NotFoundException("工作流模块未启用");
        }
        return api;
    }
}
