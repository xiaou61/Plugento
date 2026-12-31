package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端 Agent 治理中心接口（ADR-0105）：聚合视图、治理档案、评审记录与变更评审（复用工作流审批）。 */
@RestController
@RequestMapping("/api/v1/admin/governance")
public class GovernanceController {

    private final AgentGovernanceApi governanceApi;

    public GovernanceController(AgentGovernanceApi governanceApi) {
        this.governanceApi = governanceApi;
    }

    @GetMapping("/agents")
    public PageResult<AgentGovernanceApi.GovernanceAgentView> listAgents(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String riskLevel,
            @RequestParam(required = false) String autonomyLevel,
            @RequestParam(required = false) String check,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return governanceApi.listAgents(user.workspaceId(), keyword, riskLevel, autonomyLevel, check,
                new PageQuery(page, size));
    }

    @GetMapping("/summary")
    public AgentGovernanceApi.GovernanceSummaryView summary(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user) {
        return governanceApi.summary(user.workspaceId());
    }

    @GetMapping("/agents/{agentId}")
    public AgentGovernanceApi.GovernanceAgentView getAgent(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long agentId) {
        return governanceApi.getAgent(user.workspaceId(), agentId);
    }

    @AuditAction(action = "governance.agent.update", description = "更新 Agent 治理档案", targetType = "agent")
    @PutMapping("/agents/{agentId}")
    public AgentGovernanceApi.GovernanceAgentView updateProfile(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long agentId,
            @RequestBody AgentGovernanceApi.GovernanceProfileInput input,
            HttpServletRequest http) {
        AgentGovernanceApi.GovernanceAgentView view = governanceApi.updateProfile(user.workspaceId(),
                user.userId(), agentId, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(agentId));
        return view;
    }

    @AuditAction(action = "governance.agent.review", description = "记录 Agent 治理评审", targetType = "agent")
    @PostMapping("/agents/{agentId}/review")
    public AgentGovernanceApi.GovernanceAgentView recordReview(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long agentId,
            @RequestBody(required = false) AgentGovernanceApi.GovernanceReviewInput input,
            HttpServletRequest http) {
        AgentGovernanceApi.GovernanceAgentView view = governanceApi.recordReview(user.workspaceId(),
                user.userId(), agentId, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(agentId));
        return view;
    }

    @AuditAction(action = "governance.change.create", description = "提交 Agent 治理变更评审",
            targetType = "agent-governance-change")
    @PostMapping("/agents/{agentId}/change-requests")
    public AgentGovernanceApi.GovernanceChangeRequestView createChangeRequest(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long agentId,
            @RequestBody AgentGovernanceApi.GovernanceChangeInput input,
            HttpServletRequest http) {
        AgentGovernanceApi.GovernanceChangeRequestView view = governanceApi.createChangeRequest(
                user.workspaceId(), user.userId(), agentId, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @GetMapping("/change-requests")
    public PageResult<AgentGovernanceApi.GovernanceChangeRequestView> listChangeRequests(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) Long agentId,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return governanceApi.listChangeRequests(user.workspaceId(), agentId, status, new PageQuery(page, size));
    }

    @AuditAction(action = "governance.change.apply", description = "应用治理变更评审结果",
            targetType = "agent-governance-change")
    @PostMapping("/change-requests/{id}/apply")
    public AgentGovernanceApi.GovernanceChangeRequestView applyChangeRequest(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgentGovernanceApi.GovernanceChangeRequestView view = governanceApi.applyChangeRequest(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }

    @AuditAction(action = "governance.change.reject", description = "驳回 Agent 治理变更评审",
            targetType = "agent-governance-change")
    @PostMapping("/change-requests/{id}/reject")
    public AgentGovernanceApi.GovernanceChangeRequestView rejectChangeRequest(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgentGovernanceApi.GovernanceChangeRequestView view = governanceApi.rejectChangeRequest(
                user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return view;
    }
}
