package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.account.api.AuthenticatedUser;
import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.RunOperation;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 按次授权提案的会话侧接口（ADR-0104）：发起人/有确认权限的成员查看并决定提案。
 * 工作台默认走既有 /api/v1/runs/{runId}/confirm（ChatService 会同步落定提案）；本接口供授权卡片直接调用。
 */
@RestController
@RequestMapping("/api/v1/agent-authorizations")
public class AgentAuthorizationController {

    public record DecisionRequest(Boolean approve, String reason) {}

    private final AgentIdentityApi agentIdentityApi;
    private final ChatApi chatApi;

    public AgentAuthorizationController(AgentIdentityApi agentIdentityApi, ChatApi chatApi) {
        this.agentIdentityApi = agentIdentityApi;
        this.chatApi = chatApi;
    }

    @GetMapping("/{id}")
    public AgentIdentityApi.ProposalView get(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id) {
        AgentIdentityApi.ProposalView proposal = agentIdentityApi.getProposal(user.workspaceId(), id);
        chatApi.requireRunAccess(user.workspaceId(), user.userId(), proposal.runId(), RunOperation.VIEW);
        return proposal;
    }

    @AuditAction(action = "agent-auth.decision", description = "确认或拒绝按次授权提案", targetType = "agent-auth-proposal")
    @PostMapping("/{id}/decision")
    public AgentIdentityApi.ProposalView decide(
            @RequestAttribute(AuthFilter.PRINCIPAL_ATTRIBUTE) AuthenticatedUser user,
            @PathVariable long id,
            @RequestBody(required = false) DecisionRequest request,
            HttpServletRequest http) {
        if (request == null || request.approve() == null) {
            throw new IllegalArgumentException("缺少 approve");
        }
        AgentIdentityApi.ProposalView proposal = agentIdentityApi.getProposal(user.workspaceId(), id);
        chatApi.requireRunAccess(user.workspaceId(), user.userId(), proposal.runId(), RunOperation.CONFIRM);
        http.setAttribute(WebAuditSupport.TARGET_ID_ATTRIBUTE, String.valueOf(id));
        return agentIdentityApi.decideProposal(user.workspaceId(), user.userId(), id, request.approve());
    }
}
