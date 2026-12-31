package io.github.xiaou61.plugento.kernel.api.identity;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Agent 身份与按次授权端口（ADR-0104）。
 *
 * <ul>
 *   <li>工作负载身份：为 Agent（或外部工具）生成 ES256 密钥对，私钥经 SecretBox 托管，公钥以 JWKS 发布；</li>
 *   <li>出站签名：为出站 MCP 网关请求附加 HTTP Message Signatures（RFC 9421）与委托链头，失败由调用方回退现有认证；</li>
 *   <li>OAuth Token Exchange（RFC 8693）协同：签发/校验可选的 agent_token（AAuth 草案兼容，默认关闭）；</li>
 *   <li>按次授权：敏感工具调用生成「操作 + 参数摘要」提案，用户确认后签发一次性授权令牌（aat_ 前缀，库内只存哈希）。</li>
 * </ul>
 */
public interface AgentIdentityApi {

    String SUBJECT_AGENT = "AGENT";
    String SUBJECT_EXTERNAL_TOOL = "EXTERNAL_TOOL";
    String STATUS_ACTIVE = "ACTIVE";
    String STATUS_RETIRED = "RETIRED";
    String STATUS_REVOKED = "REVOKED";

    String PROPOSAL_PENDING = "PENDING";
    String PROPOSAL_APPROVED = "APPROVED";
    String PROPOSAL_DENIED = "DENIED";
    String PROPOSAL_EXPIRED = "EXPIRED";
    String PROPOSAL_CONSUMED = "CONSUMED";
    String PROPOSAL_CANCELLED = "CANCELLED";

    record IdentityView(long id, long workspaceId, String subjectType, long subjectId, String subjectName,
            String kid, String algorithm, String publicKeyJwk, String status,
            Instant createdAt, Instant rotatedAt, Instant retiredAt, Instant lastUsedAt) {}

    /** 生成工作负载身份：subjectType=AGENT 时 subjectId 为 Agent 配置 ID；EXTERNAL_TOOL 时 name 必填。 */
    record IdentityInput(String subjectType, Long subjectId, String name) {}

    record PolicyView(long id, long workspaceId, String name, String toolPattern, long agentProfileId,
            boolean enabled, long createdBy, Instant createdAt, Instant updatedAt) {}

    /** 按次授权策略：toolPattern 支持 * 通配（如 mcp__*）；agentProfileId=0 表示所有 Agent。 */
    record PolicyInput(String name, String toolPattern, Long agentProfileId, Boolean enabled) {}

    record ProposalView(long id, long workspaceId, long runId, Long sessionId, long stepId, Long agentProfileId,
            Long userId, String toolName, String operationSummary, String argumentsHash, String argumentsSummary,
            String status, String delegationJson, String tokenPrefix, Instant tokenExpiresAt,
            Long decidedBy, Instant decidedAt, Instant consumedAt, Instant expiresAt, Instant createdAt) {}

    record ProposalCreate(long workspaceId, long runId, Long sessionId, long stepId, Long agentProfileId,
            Long userId, String toolName, String operationSummary, String argumentsJson, String delegationJson) {}

    record DelegationToolView(long stepId, String toolName, String status, Long proposalId,
            String authorizationStatus, String tokenPrefix, Instant createdAt) {}

    /** 委托链视图：人 → 会话 → Agent → 工具。 */
    record DelegationChainView(long runId, long workspaceId, Long sessionId, Long humanUserId,
            Long agentProfileId, String agentName, String identityKid, String identityStatus,
            String identitySubjectType, List<DelegationToolView> tools) {}

    record WellKnownMetadata(String issuer, String jwksUri, String tokenEndpoint,
            String tokenExchangeGrantType, List<String> supportedSigningAlgs, List<String> coveredComponents,
            String signatureTag, String delegationHeader, boolean aauthCompatSupported, String aauthDraftName,
            List<String> tokenTypes) {}

    /** 出站签名结果：kid 与需附加到请求上的头（含 Content-Digest / Signature-Input / Signature / Agent-Identity）。 */
    record OutboundSignature(String kid, Map<String, String> headers) {}

    record VerifiedAgentToken(long workspaceId, long agentProfileId, String kid, Map<String, Object> claims) {}

    // ---------- 工作负载身份 ----------

    PageResult<IdentityView> listIdentities(long workspaceId, Long agentId, PageQuery query);

    IdentityView ensureIdentity(long workspaceId, long actorId, IdentityInput input);

    IdentityView rotateIdentity(long workspaceId, long actorId, long id);

    IdentityView revokeIdentity(long workspaceId, long actorId, long id);

    /** 发布 JWKS 文档（仅公钥；ACTIVE 与保留期内的 RETIRED 密钥）。 */
    List<Map<String, Object>> jwks();

    WellKnownMetadata metadata(String issuer);

    /**
     * 为出站请求生成 HTTP Message Signatures（RFC 9421，ES256）与 Content-Digest；
     * 未开启出站签名、无可用身份或签名失败时返回 null（调用方回退现有认证）。
     */
    OutboundSignature signOutbound(long workspaceId, Long agentProfileId, String method, String uri, byte[] body,
            Map<String, String> extraHeaders);

    /** 签发 compact JWS 形式的 agent_token（ES256，AAuth 草案兼容，可选能力）。 */
    String issueAgentToken(long workspaceId, long agentProfileId, String audience, long ttlSeconds);

    /** 校验 agent_token 签名、issuer、audience、有效期与密钥状态；失败抛 IllegalArgumentException。 */
    VerifiedAgentToken verifyAgentToken(String token, String expectedAudience);

    // ---------- 按次授权策略 ----------

    PageResult<PolicyView> listPolicies(long workspaceId, PageQuery query);

    PolicyView createPolicy(long workspaceId, long userId, PolicyInput input);

    PolicyView updatePolicy(long workspaceId, long id, PolicyInput input);

    void deletePolicy(long workspaceId, long id);

    /** 当前工作区是否对该工具调用要求按次授权（总开关 agentIdentity.perCallEnabled + 命中任一启用策略）。 */
    boolean requiresPerCall(long workspaceId, Long agentProfileId, String toolName);

    // ---------- 按次授权提案与一次性令牌 ----------

    long proposalTimeoutSeconds(long workspaceId);

    ProposalView createProposal(ProposalCreate create);

    ProposalView getProposal(long workspaceId, long proposalId);

    /** 用户对提案做出决定（APPROVED / DENIED），并唤醒等待中的工具调用；重复决定保持幂等。 */
    ProposalView decideProposal(long workspaceId, long userId, long proposalId, boolean approve);

    /** IM/工作台通用确认回调入口：按 runId+stepId 找到待决提案并落定；无提案时返回 false。 */
    boolean decideByRunStep(long workspaceId, long userId, long runId, long stepId, boolean approve);

    /** 等待超时后把 PENDING 提案标记为 EXPIRED。 */
    ProposalView expireProposal(long workspaceId, long proposalId);

    /** Run 被取消时把 PENDING 提案标记为 CANCELLED。 */
    ProposalView cancelProposal(long workspaceId, long proposalId);

    /** 对 APPROVED 提案签发一次性授权令牌（aat_ 前缀）；明文只返回给调用方并立即哈希存储。 */
    String issueOneTimeToken(long workspaceId, long proposalId);

    /** 校验并消费一次性授权令牌：哈希一致、未消费、未过期时标记 CONSUMED 并返回 true（仅可成功一次）。 */
    boolean consumeToken(long workspaceId, long proposalId, String token);

    PageResult<ProposalView> listProposals(long workspaceId, String status, Long runId, PageQuery query);

    DelegationChainView delegationChain(long workspaceId, long runId);
}
