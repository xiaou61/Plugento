package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import jakarta.servlet.http.HttpServletRequest;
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

/**
 * 管理端 Agent 身份与按次授权接口（ADR-0104）：
 * 工作负载身份列表/生成/轮换/撤销、按次授权策略 CRUD、按次授权提案记录与委托链查看。
 * 开关与超时在「系统设置 · Agent 身份与按次授权」分组（默认关闭）。
 */
@RestController
@RequestMapping("/api/v1/admin/agent-identities")
public class AgentIdentityController {

    private final AgentIdentityApi agentIdentityApi;

    public AgentIdentityController(AgentIdentityApi agentIdentityApi) {
        this.agentIdentityApi = agentIdentityApi;
    }

    @GetMapping
    public PageResult<AgentIdentityApi.IdentityView> list(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) Long agentId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return agentIdentityApi.listIdentities(user.workspaceId(), agentId, new PageQuery(page, size));
    }

    @AuditAction(action = "agent-identity.ensure", description = "生成 Agent 工作负载身份", targetType = "agent-identity")
    @PostMapping
    public AgentIdentityApi.IdentityView ensure(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody AgentIdentityApi.IdentityInput input,
            HttpServletRequest http) {
        AgentIdentityApi.IdentityView view = agentIdentityApi.ensureIdentity(user.workspaceId(), user.userId(),
                input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "agent-identity.rotate", description = "轮换 Agent 工作负载密钥", targetType = "agent-identity")
    @PostMapping("/{id}/rotate")
    public AgentIdentityApi.IdentityView rotate(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgentIdentityApi.IdentityView view = agentIdentityApi.rotateIdentity(user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "agent-identity.revoke", description = "撤销 Agent 工作负载身份", targetType = "agent-identity")
    @PostMapping("/{id}/revoke")
    public AgentIdentityApi.IdentityView revoke(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        AgentIdentityApi.IdentityView view = agentIdentityApi.revokeIdentity(user.workspaceId(), user.userId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @GetMapping("/policies")
    public PageResult<AgentIdentityApi.PolicyView> listPolicies(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return agentIdentityApi.listPolicies(user.workspaceId(), new PageQuery(page, size));
    }

    @AuditAction(action = "agent-identity.policy.create", description = "新建按次授权策略", targetType = "agent-auth-policy")
    @PostMapping("/policies")
    public AgentIdentityApi.PolicyView createPolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestBody AgentIdentityApi.PolicyInput input,
            HttpServletRequest http) {
        AgentIdentityApi.PolicyView view = agentIdentityApi.createPolicy(user.workspaceId(), user.userId(), input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "agent-identity.policy.update", description = "修改按次授权策略", targetType = "agent-auth-policy")
    @PutMapping("/policies/{id}")
    public AgentIdentityApi.PolicyView updatePolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody AgentIdentityApi.PolicyInput input,
            HttpServletRequest http) {
        AgentIdentityApi.PolicyView view = agentIdentityApi.updatePolicy(user.workspaceId(), id, input);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(view.id()));
        return view;
    }

    @AuditAction(action = "agent-identity.policy.delete", description = "删除按次授权策略", targetType = "agent-auth-policy")
    @DeleteMapping("/policies/{id}")
    public void deletePolicy(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            HttpServletRequest http) {
        agentIdentityApi.deletePolicy(user.workspaceId(), id);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
    }

    @GetMapping("/proposals")
    public PageResult<AgentIdentityApi.ProposalView> listProposals(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long runId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return agentIdentityApi.listProposals(user.workspaceId(), status, runId, new PageQuery(page, size));
    }

    @GetMapping("/delegations")
    public AgentIdentityApi.DelegationChainView delegation(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @RequestParam long runId) {
        return agentIdentityApi.delegationChain(user.workspaceId(), runId);
    }
}
