package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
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

    public record RunRequest(String input) {}

    public record DecisionRequest(Boolean approve) {}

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
            @RequestBody WorkflowApi.WorkflowInput input) {
        return api(user.workspaceId()).createWorkflow(user.workspaceId(), user.userId(), input);
    }

    @AuditAction(action = "workflow.update", description = "修改工作流", targetType = "workflow")
    @PutMapping("/admin/workflows/{id}")
    public WorkflowApi.WorkflowView updateWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody WorkflowApi.WorkflowInput input) {
        return api(user.workspaceId()).updateWorkflow(user.workspaceId(), id, input);
    }

    @AuditAction(action = "workflow.delete", description = "删除工作流", targetType = "workflow")
    @DeleteMapping("/admin/workflows/{id}")
    public ResponseEntity<Void> deleteWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        api(user.workspaceId()).deleteWorkflow(user.workspaceId(), id);
        return ResponseEntity.noContent().build();
    }

    @AuditAction(action = "workflow.run", description = "触发工作流", targetType = "workflow-run")
    @PostMapping("/admin/workflows/{id}/run")
    public WorkflowApi.WorkflowRunView runWorkflow(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody RunRequest request) {
        return api(user.workspaceId()).startRun(user.workspaceId(), user.userId(), id,
                request == null ? null : request.input());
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
            @RequestBody DecisionRequest request) {
        if (request == null || request.approve() == null) {
            throw new IllegalArgumentException("approve 不能为空");
        }
        return api(user.workspaceId()).decideStep(user.workspaceId(), user.userId(), id, stepIndex,
                request.approve());
    }

    @AuditAction(action = "workflow.run.cancel", description = "取消工作流运行", targetType = "workflow-run")
    @PostMapping("/admin/workflow-runs/{id}/cancel")
    public WorkflowApi.WorkflowRunView cancelRun(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        return api(user.workspaceId()).cancelRun(user.workspaceId(), user.userId(), id);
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
