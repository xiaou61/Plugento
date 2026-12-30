package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 多 Agent 工作流编排管理接口（可选模块 plugento-workflow 未启用时统一返回 404）。 */
@RestController
@RequestMapping("/api/v1")
public class WorkflowController {

    public record RunRequest(String input, Long sourceSessionId) {}

    public record DecisionRequest(Boolean approve, String comment) {}

    public record TransferRequest(Long toUserId, String comment) {}

    public record DryRunRequest(String input) {}

    private final ObjectProvider<WorkflowApi> workflowApi;
    private final PlatformSettingsApi settingsApi;

    public WorkflowController(ObjectProvider<WorkflowApi> workflowApi, PlatformSettingsApi settingsApi) {
        this.workflowApi = workflowApi;
        this.settingsApi = settingsApi;
    }

    @GetMapping("/admin/workflows")
    public PageResult<WorkflowApi.WorkflowView> listWorkflows(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listWorkflows(user.workspaceId(), new PageQuery(page, size));
    }

    /** 内置工作流模板（登录成员可用；模块未启用时 404）：含并行调研、审批后发布、子流程示例。 */
    @GetMapping("/workflow-templates")
    public List<WorkflowApi.WorkflowTemplateView> listTemplates(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return api(user.workspaceId()).listTemplates();
    }

    @GetMapping("/admin/workflows/{id}")
    public WorkflowApi.WorkflowView getWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).getWorkflow(user.workspaceId(), id);
    }

    @AuditAction(action = "workflow.create", description = "新建工作流", targetType = "workflow")
    @PostMapping("/admin/workflows")
    public WorkflowApi.WorkflowView createWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody WorkflowApi.WorkflowInput input,
            HttpServletRequest http) {
        WorkflowApi.WorkflowView view = api(user.workspaceId()).createWorkflow(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "workflow.update", description = "修改工作流", targetType = "workflow")
    @PutMapping("/admin/workflows/{id}")
    public WorkflowApi.WorkflowView updateWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody WorkflowApi.WorkflowInput input,
            HttpServletRequest http) {
        WorkflowApi.WorkflowView view = api(user.workspaceId()).updateWorkflow(user.workspaceId(), id, input,
                user.userId());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @GetMapping("/admin/workflows/{id}/versions")
    public PageResult<WorkflowApi.WorkflowVersionView> listVersions(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listVersions(user.workspaceId(), id, new PageQuery(page, size));
    }

    @AuditAction(action = "workflow.rollback", description = "回滚工作流版本", targetType = "workflow")
    @PostMapping("/admin/workflows/{id}/versions/{versionNo}/rollback")
    public WorkflowApi.WorkflowView rollback(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int versionNo,
            HttpServletRequest http) {
        WorkflowApi.WorkflowView view = api(user.workspaceId()).rollbackWorkflow(user.workspaceId(), id, versionNo);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "workflow.dry-run", description = "试运行工作流", targetType = "workflow")
    @PostMapping("/admin/workflows/{id}/dry-run")
    public WorkflowApi.DryRunView dryRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) DryRunRequest request,
            HttpServletRequest http) {
        WorkflowApi.DryRunView view = api(user.workspaceId()).dryRun(user.workspaceId(), id,
                request == null ? null : request.input());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "workflow.delete", description = "删除工作流", targetType = "workflow")
    @DeleteMapping("/admin/workflows/{id}")
    public ResponseEntity<Void> deleteWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        api(user.workspaceId()).deleteWorkflow(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "workflow.run", description = "触发工作流", targetType = "workflow-run")
    @PostMapping("/admin/workflows/{id}/run")
    public WorkflowApi.WorkflowRunView runWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody RunRequest request,
            HttpServletRequest http) {
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).startRun(user.workspaceId(), user.userId(), id,
                request == null ? null : request.input(),
                request == null ? null : request.sourceSessionId());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(run.id()));
        return run;
    }

    @GetMapping("/admin/workflow-runs")
    public PageResult<WorkflowApi.WorkflowRunView> listRuns(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) Long workflowId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return api(user.workspaceId()).listRuns(user.workspaceId(), workflowId, new PageQuery(page, size));
    }

    @GetMapping("/admin/workflow-runs/{id}")
    public WorkflowApi.WorkflowRunView getRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).getRun(user.workspaceId(), id);
    }

    @AuditAction(action = "workflow.run.decide", description = "审批工作流步骤", targetType = "workflow-run")
    @PostMapping("/admin/workflow-runs/{id}/steps/{stepIndex}/decision")
    public WorkflowApi.WorkflowRunView decideStep(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int stepIndex,
            @RequestBody DecisionRequest request,
            HttpServletRequest http) {
        if (request == null || request.approve() == null) {
            throw new IllegalArgumentException("approve 不能为空");
        }
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).decideStep(user.workspaceId(), user.userId(), id,
                stepIndex, request.approve(), request.comment());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return run;
    }

    @AuditAction(action = "workflow.run.transfer", description = "转交工作流审批", targetType = "workflow-run")
    @PostMapping("/admin/workflow-runs/{id}/steps/{stepIndex}/transfer")
    public WorkflowApi.WorkflowRunView transferStep(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @PathVariable int stepIndex,
            @RequestBody(required = false) TransferRequest request,
            HttpServletRequest http) {
        if (request == null || request.toUserId() == null) {
            throw new IllegalArgumentException("toUserId 不能为空");
        }
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).transferStep(user.workspaceId(), user.userId(),
                id, stepIndex, request.toUserId(), request.comment());
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return run;
    }

    @AuditAction(action = "workflow.run.cancel", description = "取消工作流运行", targetType = "workflow-run")
    @PostMapping("/admin/workflow-runs/{id}/cancel")
    public WorkflowApi.WorkflowRunView cancelRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        WorkflowApi.WorkflowRunView run = api(user.workspaceId()).cancelRun(user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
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
