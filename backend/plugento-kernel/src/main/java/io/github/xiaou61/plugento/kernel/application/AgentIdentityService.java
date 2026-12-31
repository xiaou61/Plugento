package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.identity.AgentTokenJwt;
import io.github.xiaou61.plugento.kernel.identity.EcJose;
import io.github.xiaou61.plugento.kernel.identity.HttpMessageSignatures;
import io.github.xiaou61.plugento.kernel.persistence.AgentAuthPolicyMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentAuthPolicyRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentAuthProposalMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentAuthProposalRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentIdentityMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentIdentityRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionRow;
import io.github.xiaou61.plugento.kernel.tool.ConfirmationGate;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Agent 身份与按次授权（ADR-0104）：
 * 工作负载 ES256 密钥（私钥 SecretBox 托管、公钥 JWKS 发布）、出站 HTTP Message Signatures、
 * 可选 agent_token（AAuth 草案兼容）、按次授权策略/提案/一次性令牌与委托链。
 */
@Service
public class AgentIdentityService implements AgentIdentityApi {

    private static final Logger log = LoggerFactory.getLogger(AgentIdentityService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final long POLICY_CACHE_TTL_MS = 3000;
    private static final long TOKEN_TTL_SECONDS = 120;
    private static final Pattern PATTERN_ALLOWED = Pattern.compile("^[A-Za-z0-9_.:*\\-]+$");
    private static final Set<String> PROPOSAL_STATUSES = Set.of(PROPOSAL_PENDING, PROPOSAL_APPROVED,
            PROPOSAL_DENIED, PROPOSAL_EXPIRED, PROPOSAL_CONSUMED, PROPOSAL_CANCELLED);
    private static final List<String> SENSITIVE_KEY_HINTS = List.of("token", "secret", "password", "passwd",
            "apikey", "api_key", "credential", "authorization", "cookie", "private", "signature");
    private static final String DEFAULT_EXTERNAL_SUBJECT_NAME = "external-tool";

    private final AgentIdentityMapper identityMapper;
    private final AgentAuthPolicyMapper policyMapper;
    private final AgentAuthProposalMapper proposalMapper;
    private final AgentProfileMapper agentProfileMapper;
    private final RunMapper runMapper;
    private final SessionMapper sessionMapper;
    private final SecretCipher secretCipher;
    private final PlatformSettingsApi settingsApi;
    private final AuditLogApi auditLogApi;
    private final ConfirmationGate confirmationGate;
    private final String configuredIssuer;
    private final int keyRetentionDays;
    private final Map<Long, PolicySnapshot> policyCache = new ConcurrentHashMap<>();

    private record PolicyRule(long agentProfileId, Pattern pattern) {}

    private record PolicySnapshot(long loadedAt, List<PolicyRule> rules) {}

    public AgentIdentityService(AgentIdentityMapper identityMapper, AgentAuthPolicyMapper policyMapper,
            AgentAuthProposalMapper proposalMapper, AgentProfileMapper agentProfileMapper, RunMapper runMapper,
            SessionMapper sessionMapper, SecretCipher secretCipher, PlatformSettingsApi settingsApi,
            AuditLogApi auditLogApi, ConfirmationGate confirmationGate,
            @Value("${plugento.agent-identity.issuer:}") String configuredIssuer,
            @Value("${plugento.agent-identity.key-retention-days:30}") int keyRetentionDays) {
        this.identityMapper = identityMapper;
        this.policyMapper = policyMapper;
        this.proposalMapper = proposalMapper;
        this.agentProfileMapper = agentProfileMapper;
        this.runMapper = runMapper;
        this.sessionMapper = sessionMapper;
        this.secretCipher = secretCipher;
        this.settingsApi = settingsApi;
        this.auditLogApi = auditLogApi;
        this.confirmationGate = confirmationGate;
        this.configuredIssuer = configuredIssuer == null ? "" : configuredIssuer.trim();
        this.keyRetentionDays = Math.max(1, Math.min(keyRetentionDays, 90));
    }

    // ---------- 工作负载身份 ----------

    @Override
    public PageResult<IdentityView> listIdentities(long workspaceId, Long agentId, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        List<IdentityView> items = new ArrayList<>();
        for (AgentIdentityRow row : identityMapper.listByWorkspace(workspaceId)) {
            if (agentId != null && !(SUBJECT_AGENT.equals(row.subjectType) && agentId.equals(row.subjectId))) {
                continue;
            }
            items.add(toView(row));
        }
        return PageResult.slice(items, page);
    }

    @Override
    @Transactional
    public synchronized IdentityView ensureIdentity(long workspaceId, long actorId, IdentityInput input) {
        Subject subject = resolveSubject(workspaceId, input);
        AgentIdentityRow existing = findActive(subject);
        if (existing != null) {
            return toView(existing);
        }
        AgentIdentityRow row = createIdentityRow(subject, Instant.now());
        AuditChanges.record("agent-identity", null, identitySnapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public IdentityView rotateIdentity(long workspaceId, long actorId, long id) {
        AgentIdentityRow row = identityMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 身份不存在：" + id));
        if (STATUS_REVOKED.equals(row.status)) {
            throw new IllegalArgumentException("身份已撤销，不能轮换；请重新生成身份");
        }
        Instant now = Instant.now();
        Subject subject = new Subject(workspaceId, row.subjectType, row.subjectId == null ? 0 : row.subjectId,
                row.subjectName == null ? "" : row.subjectName);
        retireActive(subject, now);
        AgentIdentityRow created = createIdentityRow(subject, now);
        AuditChanges.record("agent-identity", identitySnapshot(row), identitySnapshot(created));
        return toView(created);
    }

    @Override
    @Transactional
    public IdentityView revokeIdentity(long workspaceId, long actorId, long id) {
        AgentIdentityRow row = identityMapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 身份不存在：" + id));
        if (STATUS_REVOKED.equals(row.status)) {
            return toView(row);
        }
        Map<String, Object> before = identitySnapshot(row);
        identityMapper.revoke(id, workspaceId, Instant.now());
        AgentIdentityRow updated = identityMapper.findById(id, workspaceId).orElse(row);
        AuditChanges.record("agent-identity", before, identitySnapshot(updated));
        return toView(updated);
    }

    @Override
    public List<Map<String, Object>> jwks() {
        Instant cutoff = Instant.now().minus(Duration.ofDays(keyRetentionDays));
        List<Map<String, Object>> keys = new ArrayList<>();
        for (AgentIdentityRow row : identityMapper.listPublished(cutoff)) {
            try {
                Map<String, Object> jwk = parseJwk(row.publicKeyJwk);
                if (jwk != null) {
                    if (!jwk.containsKey("kid") && row.kid != null) {
                        jwk.put("kid", row.kid);
                    }
                    keys.add(jwk);
                }
            } catch (RuntimeException e) {
                log.warn("解析 JWK 失败（kid={}）：{}", row.kid, Utils.errorMessage(e, 200));
            }
        }
        return keys;
    }

    @Override
    public WellKnownMetadata metadata(String issuer) {
        String base = issuer == null || issuer.isBlank() ? issuerForToken() : trimTrailingSlash(issuer.trim());
        return new WellKnownMetadata(
                base,
                base + "/.well-known/agent-jwks.json",
                base + "/api/v1/oauth/token",
                "urn:ietf:params:oauth:grant-type:token-exchange",
                List.of(HttpMessageSignatures.ALG),
                HttpMessageSignatures.BASE_COMPONENTS,
                HttpMessageSignatures.TAG,
                HttpMessageSignatures.HEADER_AGENT_DELEGATION,
                true,
                "draft-hardt-oauth-aauth-protocol",
                List.of("urn:ietf:params:oauth:token-type:access_token",
                        "urn:ietf:params:oauth:token-type:jwt",
                        "urn:aauth:token-type:agent_token"));
    }

    @Override
    public OutboundSignature signOutbound(long workspaceId, Long agentProfileId, String method, String uri,
            byte[] body, Map<String, String> extraHeaders) {
        if (agentProfileId == null || agentProfileId <= 0) {
            return null;
        }
        try {
            if (!settingsApi.getBoolean(workspaceId, "agentIdentity.signOutbound")) {
                return null;
            }
            AgentProfileRow agent = agentProfileMapper.findById(agentProfileId, workspaceId).orElse(null);
            if (agent == null) {
                return null;
            }
            AgentIdentityRow row = identityMapper
                    .findActiveBySubject(workspaceId, SUBJECT_AGENT, agentProfileId).orElse(null);
            if (row == null) {
                // 首次按需生成身份；不走 AuditChanges（出站调用线程无请求拦截器清理 ThreadLocal）
                Subject subject = new Subject(workspaceId, SUBJECT_AGENT, agentProfileId,
                        Utils.truncate(agent.name == null ? ("agent-" + agentProfileId) : agent.name, 100));
                row = createIdentityRow(subject, Instant.now());
                audit(workspaceId, null, "system", "Agent 身份", "SYSTEM", "agent-identity.auto-provision",
                        "按需生成 Agent 工作负载身份", "agent-identity", String.valueOf(row.id), null,
                        identitySnapshot(row));
            }
            PrivateKey privateKey = privateKey(row);
            Instant now = Instant.now();
            HttpMessageSignatures.Signed signed = HttpMessageSignatures.sign(method, uri, body, extraHeaders,
                    row.kid, privateKey, now);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put(HttpMessageSignatures.HEADER_CONTENT_DIGEST, signed.contentDigest());
            headers.put(HttpMessageSignatures.HEADER_SIGNATURE_INPUT, signed.signatureInput());
            headers.put(HttpMessageSignatures.HEADER_SIGNATURE, signed.signature());
            headers.put(HttpMessageSignatures.HEADER_AGENT_IDENTITY, row.kid);
            if (extraHeaders != null) {
                headers.putAll(extraHeaders);
            }
            identityMapper.touchLastUsed(row.id, now);
            return new OutboundSignature(row.kid, headers);
        } catch (RuntimeException e) {
            log.warn("出站请求签名失败，回退现有认证（agent={}）：{}", agentProfileId, Utils.errorMessage(e, 200));
            return null;
        }
    }

    @Override
    public String issueAgentToken(long workspaceId, long agentProfileId, String audience, long ttlSeconds) {
        AgentProfileRow agent = agentProfileMapper.findById(agentProfileId, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在"));
        AgentIdentityRow row = identityMapper
                .findActiveBySubject(workspaceId, SUBJECT_AGENT, agentProfileId).orElse(null);
        if (row == null) {
            Subject subject = new Subject(workspaceId, SUBJECT_AGENT, agentProfileId,
                    Utils.truncate(agent.name == null ? ("agent-" + agentProfileId) : agent.name, 100));
            row = createIdentityRow(subject, Instant.now());
            audit(workspaceId, null, "system", "Agent 身份", "SYSTEM", "agent-identity.auto-provision",
                    "按需生成 Agent 工作负载身份", "agent-identity", String.valueOf(row.id), null,
                    identitySnapshot(row));
        }
        Instant now = Instant.now();
        long ttl = Math.max(30, Math.min(ttlSeconds, 3600));
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuerForToken());
        claims.put("sub", "agent:" + agentProfileId);
        if (audience != null && !audience.isBlank()) {
            claims.put("aud", audience.trim());
        }
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(ttl).getEpochSecond());
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("workspace_id", workspaceId);
        claims.put("agent_id", agentProfileId);
        return AgentTokenJwt.mint(row.kid, claims, privateKey(row));
    }

    @Override
    public VerifiedAgentToken verifyAgentToken(String token, String expectedAudience) {
        AgentTokenJwt.Decoded decoded = AgentTokenJwt.decode(token);
        String kid = decoded.kid();
        if (kid == null || kid.isBlank()) {
            throw new IllegalArgumentException("agent_token 缺少 kid");
        }
        AgentIdentityRow row = identityMapper.findByKid(kid)
                .orElseThrow(() -> new IllegalArgumentException("agent_token 引用的身份不存在"));
        if (STATUS_REVOKED.equals(row.status)) {
            throw new IllegalArgumentException("agent_token 引用的身份已撤销");
        }
        Map<String, Object> jwk = parseJwk(row.publicKeyJwk);
        if (!AgentTokenJwt.verifySignature(decoded, HttpMessageSignatures.publicKeyFromJwk(jwk))) {
            throw new IllegalArgumentException("agent_token 签名校验失败");
        }
        Map<String, Object> payload = decoded.payload();
        Instant now = Instant.now();
        Object exp = payload.get("exp");
        if (!(exp instanceof Number number) || number.longValue() <= now.getEpochSecond()) {
            throw new IllegalArgumentException("agent_token 已过期");
        }
        Object iat = payload.get("iat");
        if (iat instanceof Number issuedAtNumber && issuedAtNumber.longValue() > now.getEpochSecond() + 300) {
            throw new IllegalArgumentException("agent_token 签发时间无效");
        }
        if (!configuredIssuer.isBlank() && !configuredIssuer.equals(String.valueOf(payload.get("iss")))) {
            throw new IllegalArgumentException("agent_token 签发方不匹配");
        }
        if (expectedAudience != null && !expectedAudience.isBlank()
                && !audienceMatches(payload.get("aud"), expectedAudience)) {
            throw new IllegalArgumentException("agent_token 受众不匹配");
        }
        long tokenWorkspace = asLong(payload.get("workspace_id"));
        long agentId = asLong(payload.get("agent_id"));
        if (tokenWorkspace != row.workspaceId
                || (SUBJECT_AGENT.equals(row.subjectType) && agentId != row.subjectId)) {
            throw new IllegalArgumentException("agent_token 与身份归属不一致");
        }
        return new VerifiedAgentToken(tokenWorkspace, agentId, kid,
                java.util.Collections.unmodifiableMap(new LinkedHashMap<>(payload)));
    }

    // ---------- 按次授权策略 ----------

    @Override
    public PageResult<PolicyView> listPolicies(long workspaceId, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        List<PolicyView> items = policyMapper.listByWorkspace(workspaceId).stream().map(AgentIdentityService::toView)
                .toList();
        return PageResult.slice(items, page);
    }

    @Override
    @Transactional
    public PolicyView createPolicy(long workspaceId, long userId, PolicyInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        AgentAuthPolicyRow row = new AgentAuthPolicyRow();
        row.workspaceId = workspaceId;
        row.name = requireName(input.name());
        row.toolPattern = requirePattern(input.toolPattern());
        row.agentProfileId = resolvePolicyAgent(workspaceId, input.agentProfileId());
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = userId;
        Instant now = Instant.now();
        row.createdAt = now;
        row.updatedAt = now;
        policyMapper.insert(row);
        invalidatePolicies(workspaceId);
        PolicyView view = toView(row);
        AuditChanges.record("agent-auth-policy", null, policySnapshot(view));
        return view;
    }

    @Override
    @Transactional
    public PolicyView updatePolicy(long workspaceId, long id, PolicyInput input) {
        AgentAuthPolicyRow row = policyMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("按次授权策略不存在：" + id));
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        PolicyView before = toView(row);
        if (input.name() != null) {
            row.name = requireName(input.name());
        }
        if (input.toolPattern() != null) {
            row.toolPattern = requirePattern(input.toolPattern());
        }
        if (input.agentProfileId() != null) {
            row.agentProfileId = resolvePolicyAgent(workspaceId, input.agentProfileId());
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        policyMapper.update(row);
        invalidatePolicies(workspaceId);
        PolicyView after = toView(row);
        AuditChanges.record("agent-auth-policy", policySnapshot(before), policySnapshot(after));
        return after;
    }

    @Override
    @Transactional
    public void deletePolicy(long workspaceId, long id) {
        AgentAuthPolicyRow row = policyMapper.find(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("按次授权策略不存在：" + id));
        policyMapper.delete(id, workspaceId);
        invalidatePolicies(workspaceId);
        AuditChanges.record("agent-auth-policy", policySnapshot(toView(row)), null);
    }

    @Override
    public boolean requiresPerCall(long workspaceId, Long agentProfileId, String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return false;
        }
        if (!settingsApi.getBoolean(workspaceId, "agentIdentity.perCallEnabled")) {
            return false;
        }
        for (PolicyRule rule : policySnapshot(workspaceId).rules()) {
            if (rule.agentProfileId() != 0 && (agentProfileId == null || rule.agentProfileId() != agentProfileId)) {
                continue;
            }
            if (rule.pattern().matcher(toolName).matches()) {
                return true;
            }
        }
        return false;
    }

    // ---------- 按次授权提案与一次性令牌 ----------

    @Override
    public long proposalTimeoutSeconds(long workspaceId) {
        int value = settingsApi.getInt(workspaceId, "agentIdentity.proposalTimeoutSeconds");
        return Math.max(60, Math.min(540, value));
    }

    @Override
    @Transactional
    public ProposalView createProposal(ProposalCreate create) {
        if (create == null || create.toolName() == null || create.toolName().isBlank()) {
            throw new IllegalArgumentException("工具名不能为空");
        }
        Instant now = Instant.now();
        String rawArgs = create.argumentsJson() == null || create.argumentsJson().isBlank() ? "{}"
                : create.argumentsJson();
        AgentAuthProposalRow row = new AgentAuthProposalRow();
        row.workspaceId = create.workspaceId();
        row.runId = create.runId();
        row.sessionId = create.sessionId();
        row.stepId = create.stepId();
        row.agentProfileId = create.agentProfileId();
        row.userId = create.userId();
        row.toolName = Utils.truncate(create.toolName(), 200);
        row.operationSummary = Utils.truncate(create.operationSummary() == null || create.operationSummary().isBlank()
                ? create.toolName() : create.operationSummary(), 255);
        row.argumentsHash = Utils.sha256Hex(rawArgs);
        row.argumentsSummary = summarizeArguments(rawArgs);
        row.status = PROPOSAL_PENDING;
        row.delegationJson = Utils.truncate(create.delegationJson() == null || create.delegationJson().isBlank()
                ? "{}" : create.delegationJson(), 1000);
        row.expiresAt = now.plusSeconds(proposalTimeoutSeconds(create.workspaceId()));
        row.createdAt = now;
        proposalMapper.insert(row);
        Map<String, Object> detail = proposalSnapshot(row);
        audit(create.workspaceId(), create.userId(), "user:" + (create.userId() == null ? "0" : create.userId()),
                null, "MEMBER", "agent-auth.proposal.created", "按次授权提案：" + row.toolName,
                "agent-auth-proposal", String.valueOf(row.id), null, detail);
        return toView(row);
    }

    @Override
    public ProposalView getProposal(long workspaceId, long proposalId) {
        return toView(requireProposal(workspaceId, proposalId));
    }

    @Override
    @Transactional
    public ProposalView decideProposal(long workspaceId, long userId, long proposalId, boolean approve) {
        AgentAuthProposalRow row = requireProposal(workspaceId, proposalId);
        Instant now = Instant.now();
        if (PROPOSAL_PENDING.equals(row.status)) {
            if (row.expiresAt != null && row.expiresAt.isBefore(now)) {
                if (proposalMapper.markExpired(row.id, workspaceId) == 1) {
                    audit(workspaceId, userId, "user:" + userId, null, "MEMBER", "agent-auth.expired",
                            "按次授权提案已过期：" + row.toolName, "agent-auth-proposal", String.valueOf(row.id),
                            null, Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName));
                }
                decideGate(row.runId, row.stepId, false);
                return toView(requireProposal(workspaceId, proposalId));
            }
            String status = approve ? PROPOSAL_APPROVED : PROPOSAL_DENIED;
            if (proposalMapper.markDecided(row.id, workspaceId, status, userId, now) == 1) {
                audit(workspaceId, userId, "user:" + userId, null, "MEMBER",
                        approve ? "agent-auth.approved" : "agent-auth.denied",
                        (approve ? "批准按次授权：" : "拒绝按次授权：") + row.toolName,
                        "agent-auth-proposal", String.valueOf(row.id), null,
                        Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName,
                                "argumentsHash", row.argumentsHash, "approved", approve));
                decideGate(row.runId, row.stepId, approve);
            }
        } else {
            // 幂等：已处理/已过期时仍按当前状态唤醒等待者（仅批准状态放行）
            decideGate(row.runId, row.stepId, PROPOSAL_APPROVED.equals(row.status));
        }
        return toView(requireProposal(workspaceId, proposalId));
    }

    @Override
    @Transactional
    public boolean decideByRunStep(long workspaceId, long userId, long runId, long stepId, boolean approve) {
        AgentAuthProposalRow row = proposalMapper.findPendingByRunStep(runId, stepId).orElse(null);
        if (row == null || row.workspaceId == null || row.workspaceId != workspaceId) {
            return false;
        }
        decideProposal(workspaceId, userId, row.id, approve);
        return true;
    }

    @Override
    @Transactional
    public ProposalView expireProposal(long workspaceId, long proposalId) {
        AgentAuthProposalRow row = requireProposal(workspaceId, proposalId);
        if (!PROPOSAL_PENDING.equals(row.status)) {
            return toView(row);
        }
        if (proposalMapper.markExpired(row.id, workspaceId) == 1) {
            audit(workspaceId, null, "system", "Agent 身份", "SYSTEM", "agent-auth.expired",
                    "按次授权提案已过期：" + row.toolName, "agent-auth-proposal", String.valueOf(row.id), null,
                    Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName));
        }
        decideGate(row.runId, row.stepId, false);
        return toView(requireProposal(workspaceId, proposalId));
    }

    @Override
    @Transactional
    public ProposalView cancelProposal(long workspaceId, long proposalId) {
        AgentAuthProposalRow row = requireProposal(workspaceId, proposalId);
        if (!PROPOSAL_PENDING.equals(row.status)) {
            return toView(row);
        }
        if (proposalMapper.markCancelled(row.id, workspaceId, Instant.now()) == 1) {
            audit(workspaceId, null, "system", "Agent 身份", "SYSTEM", "agent-auth.cancelled",
                    "按次授权提案已随运行取消：" + row.toolName, "agent-auth-proposal", String.valueOf(row.id), null,
                    Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName));
        }
        decideGate(row.runId, row.stepId, false);
        return toView(requireProposal(workspaceId, proposalId));
    }

    @Override
    @Transactional
    public String issueOneTimeToken(long workspaceId, long proposalId) {
        AgentAuthProposalRow row = requireProposal(workspaceId, proposalId);
        Instant now = Instant.now();
        if (PROPOSAL_PENDING.equals(row.status)) {
            // 兜底：等待唤醒已批准但提案未落定时补记批准人（通常由 decideProposal/decideByRunStep 先行落定）
            if (row.expiresAt != null && row.expiresAt.isBefore(now)) {
                throw new IllegalStateException("按次授权提案已过期，不能签发令牌");
            }
            if (proposalMapper.markDecided(row.id, workspaceId, PROPOSAL_APPROVED, row.userId, now) == 1) {
                audit(workspaceId, row.userId, "user:" + row.userId, null, "MEMBER", "agent-auth.approved",
                        "批准按次授权：" + row.toolName, "agent-auth-proposal", String.valueOf(row.id), null,
                        Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName,
                                "approved", true));
            }
            // 决策事务可能刚刚提交（网关在 confirmationGate.decide 唤醒后可能先于此事务可见），必须重读最终状态
            row = requireProposal(workspaceId, proposalId);
        }
        if (!PROPOSAL_APPROVED.equals(row.status)) {
            throw new IllegalStateException("按次授权提案未批准（状态：" + row.status + "），不能签发令牌");
        }
        if (row.tokenHash != null) {
            throw new IllegalStateException("一次性授权令牌已签发");
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = "aat_" + HexFormat.of().formatHex(raw);
        String hash = Utils.sha256Hex(token);
        String prefix = token.substring(0, 12);
        Instant expiresAt = now.plusSeconds(TOKEN_TTL_SECONDS);
        if (proposalMapper.setToken(row.id, workspaceId, hash, prefix, expiresAt) != 1) {
            throw new IllegalStateException("一次性授权令牌已签发");
        }
        audit(workspaceId, row.userId, "user:" + row.userId, null, "MEMBER", "agent-auth.token.issued",
                "签发一次性授权令牌：" + row.toolName, "agent-auth-proposal", String.valueOf(row.id), null,
                Map.of("proposalId", row.id, "runId", row.runId, "toolName", row.toolName,
                        "tokenPrefix", prefix, "expiresAt", expiresAt.toString()));
        row.tokenPrefix = prefix;
        row.tokenExpiresAt = expiresAt;
        return token;
    }

    @Override
    @Transactional
    public boolean consumeToken(long workspaceId, long proposalId, String token) {
        if (token == null || !token.startsWith("aat_")) {
            return false;
        }
        Instant now = Instant.now();
        String hash = Utils.sha256Hex(token);
        if (proposalMapper.consume(proposalId, workspaceId, hash, now) != 1) {
            return false;
        }
        AgentAuthProposalRow row = proposalMapper.findById(proposalId, workspaceId).orElse(null);
        String prefix = token.length() >= 12 ? token.substring(0, 12) : token;
        audit(workspaceId, row == null ? null : row.userId, "system", "Agent 身份", "SYSTEM",
                "agent-auth.token.consumed", "消费一次性授权令牌" + (row == null ? "" : "：" + row.toolName),
                "agent-auth-proposal", String.valueOf(proposalId), null,
                Map.of("proposalId", proposalId, "tokenPrefix", prefix));
        return true;
    }

    @Override
    public PageResult<ProposalView> listProposals(long workspaceId, String status, Long runId, PageQuery query) {
        PageQuery page = query == null ? new PageQuery(1, 10) : query;
        String normalized = null;
        if (status != null && !status.isBlank()) {
            normalized = status.trim().toUpperCase(Locale.ROOT);
            if (!PROPOSAL_STATUSES.contains(normalized)) {
                throw new IllegalArgumentException("不支持的状态筛选：" + status);
            }
        }
        long total = proposalMapper.countFiltered(workspaceId, normalized, runId);
        List<ProposalView> items = proposalMapper.listFiltered(workspaceId, normalized, runId, page.size(),
                page.offset()).stream().map(AgentIdentityService::toView).toList();
        return PageResult.of(items, total, page);
    }

    @Override
    public DelegationChainView delegationChain(long workspaceId, long runId) {
        RunRow run = runMapper.findById(runId)
                .orElseThrow(() -> new NotFoundException("运行不存在：" + runId));
        SessionRow session = run.sessionId == null ? null : sessionMapper.findById(run.sessionId).orElse(null);
        if (session == null || session.workspaceId == null || session.workspaceId != workspaceId) {
            throw new NotFoundException("运行不存在：" + runId);
        }
        Long humanUserId = run.initiatorUserId != null ? run.initiatorUserId : session.userId;
        Long agentProfileId = run.agentProfileId != null ? run.agentProfileId : session.agentProfileId;
        String agentName = null;
        String identityKid = null;
        String identityStatus = null;
        String identitySubjectType = null;
        if (agentProfileId != null) {
            agentName = agentProfileMapper.findById(agentProfileId, workspaceId).map(row -> row.name).orElse(null);
            AgentIdentityRow identity = identityMapper
                    .findActiveBySubject(workspaceId, SUBJECT_AGENT, agentProfileId).orElse(null);
            if (identity != null) {
                identityKid = identity.kid;
                identityStatus = identity.status;
                identitySubjectType = identity.subjectType;
            }
        }
        List<DelegationToolView> tools = new ArrayList<>();
        for (AgentAuthProposalRow row : proposalMapper.listByRun(workspaceId, runId)) {
            tools.add(new DelegationToolView(row.stepId == null ? 0 : row.stepId, row.toolName, row.status,
                    row.id, row.status, row.tokenPrefix, row.createdAt));
        }
        return new DelegationChainView(runId, workspaceId, run.sessionId, humanUserId, agentProfileId, agentName,
                identityKid, identityStatus, identitySubjectType, tools);
    }

    // ---------- 内部工具 ----------

    private record Subject(long workspaceId, String subjectType, long subjectId, String subjectName) {}

    private Subject resolveSubject(long workspaceId, IdentityInput input) {
        String type = input == null || input.subjectType() == null || input.subjectType().isBlank()
                ? SUBJECT_AGENT : input.subjectType().trim().toUpperCase(Locale.ROOT);
        if (SUBJECT_AGENT.equals(type)) {
            if (input == null || input.subjectId() == null || input.subjectId() <= 0) {
                throw new IllegalArgumentException("请指定 Agent（subjectId）");
            }
            AgentProfileRow agent = agentProfileMapper.findById(input.subjectId(), workspaceId)
                    .orElseThrow(() -> new NotFoundException("Agent 不存在：" + input.subjectId()));
            return new Subject(workspaceId, SUBJECT_AGENT, agent.id,
                    Utils.truncate(agent.name == null ? ("agent-" + agent.id) : agent.name, 100));
        }
        if (SUBJECT_EXTERNAL_TOOL.equals(type)) {
            String name = input == null ? null : Utils.requireText(input.name(), "外部工具名称", 100);
            return new Subject(workspaceId, SUBJECT_EXTERNAL_TOOL, 0, name);
        }
        throw new IllegalArgumentException("subjectType 仅支持 AGENT 或 EXTERNAL_TOOL");
    }

    private AgentIdentityRow findActive(Subject subject) {
        if (SUBJECT_EXTERNAL_TOOL.equals(subject.subjectType())) {
            return identityMapper.findActiveBySubjectName(subject.workspaceId(), subject.subjectType(),
                    subject.subjectName()).orElse(null);
        }
        return identityMapper.findActiveBySubject(subject.workspaceId(), subject.subjectType(), subject.subjectId())
                .orElse(null);
    }

    private void retireActive(Subject subject, Instant now) {
        if (SUBJECT_EXTERNAL_TOOL.equals(subject.subjectType())) {
            identityMapper.retireActiveBySubjectName(subject.workspaceId(), subject.subjectType(),
                    subject.subjectName(), now);
        } else {
            identityMapper.retireActiveBySubject(subject.workspaceId(), subject.subjectType(), subject.subjectId(),
                    now);
        }
    }

    private AgentIdentityRow createIdentityRow(Subject subject, Instant now) {
        KeyPair keyPair = EcJose.generateKeyPair();
        ECPublicKey publicKey = (ECPublicKey) keyPair.getPublic();
        String kid = "agk_" + Utils.sha256Hex(publicKey.getEncoded()).substring(0, 24);
        Map<String, Object> jwk = HttpMessageSignatures.toJwk(publicKey, kid);
        AgentIdentityRow row = new AgentIdentityRow();
        row.workspaceId = subject.workspaceId();
        row.subjectType = subject.subjectType();
        row.subjectId = subject.subjectId();
        row.subjectName = subject.subjectName() == null ? DEFAULT_EXTERNAL_SUBJECT_NAME : subject.subjectName();
        row.kid = kid;
        row.algorithm = HttpMessageSignatures.ALG;
        row.publicKeyJwk = Utils.stringify(jwk);
        row.privateKeyEnc = secretCipher.encrypt(
                Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded()));
        row.status = STATUS_ACTIVE;
        row.createdAt = now;
        identityMapper.insert(row);
        return row;
    }

    private PrivateKey privateKey(AgentIdentityRow row) {
        String encoded = secretCipher.decrypt(row.privateKeyEnc);
        return EcJose.privateKeyFromPkcs8(Base64.getDecoder().decode(encoded));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseJwk(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        Object parsed = Utils.jsonMapper().readValue(json, Map.class);
        return parsed instanceof Map<?, ?> map ? new LinkedHashMap<>((Map<String, Object>) map) : null;
    }

    private PolicySnapshot policySnapshot(long workspaceId) {
        long now = System.currentTimeMillis();
        PolicySnapshot cached = policyCache.get(workspaceId);
        if (cached != null && now - cached.loadedAt() < POLICY_CACHE_TTL_MS) {
            return cached;
        }
        List<PolicyRule> rules = new ArrayList<>();
        for (AgentAuthPolicyRow row : policyMapper.listByWorkspace(workspaceId)) {
            if (row.enabled != null && !row.enabled) {
                continue;
            }
            try {
                rules.add(new PolicyRule(row.agentProfileId == null ? 0 : row.agentProfileId,
                        globToPattern(row.toolPattern)));
            } catch (RuntimeException e) {
                log.warn("忽略非法按次授权策略（id={}）：{}", row.id, Utils.errorMessage(e, 200));
            }
        }
        PolicySnapshot snapshot = new PolicySnapshot(now, List.copyOf(rules));
        policyCache.put(workspaceId, snapshot);
        return snapshot;
    }

    private void invalidatePolicies(long workspaceId) {
        policyCache.remove(workspaceId);
    }

    private long resolvePolicyAgent(long workspaceId, Long agentProfileId) {
        if (agentProfileId == null || agentProfileId <= 0) {
            return 0;
        }
        if (agentProfileMapper.findById(agentProfileId, workspaceId).isEmpty()) {
            throw new NotFoundException("Agent 不存在：" + agentProfileId);
        }
        return agentProfileId;
    }

    private static String requireName(String name) {
        return Utils.requireText(name, "策略名称", 100);
    }

    private static String requirePattern(String pattern) {
        String value = Utils.requireText(pattern, "工具匹配模式", 200);
        if (!PATTERN_ALLOWED.matcher(value).matches()) {
            throw new IllegalArgumentException("工具匹配模式只能包含字母、数字、下划线、点、冒号、短横线与 * 通配符");
        }
        if (value.replace("*", "").isEmpty()) {
            throw new IllegalArgumentException("工具匹配模式不能全是通配符，请至少指定一个工具名前缀");
        }
        // 预先编译校验正则（转义后不会失败，但保持一次显式校验）
        globToPattern(value);
        return value;
    }

    private static Pattern globToPattern(String glob) {
        if (glob == null || glob.isBlank()) {
            throw new IllegalArgumentException("工具匹配模式不能为空");
        }
        StringBuilder regex = new StringBuilder("^");
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (literal.length() > 0) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(".*");
            } else {
                literal.append(c);
            }
        }
        if (literal.length() > 0) {
            regex.append(Pattern.quote(literal.toString()));
        }
        regex.append('$');
        return Pattern.compile(regex.toString());
    }

    /** 生成参数摘要：敏感键值打码、长文本截断，不落完整原文；原文仅以 SHA-256 摘要绑定。 */
    static String summarizeArguments(String rawArgs) {
        String fallback = "（非 JSON 对象参数，已省略原文）";
        try {
            JsonNode root = Utils.jsonMapper().readTree(rawArgs);
            if (root == null || !root.isObject()) {
                return fallback;
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : root.properties()) {
                String key = entry.getKey();
                JsonNode value = entry.getValue();
                if (isSensitiveKey(key)) {
                    summary.put(key, "***");
                } else if (value == null || value.isNull()) {
                    summary.put(key, null);
                } else if (value.isString()) {
                    summary.put(key, Utils.truncate(value.asText(), 120));
                } else if (value.isNumber() || value.isBoolean()) {
                    summary.put(key, value.asText());
                } else {
                    summary.put(key, Utils.truncate(Utils.stringify(value), 200));
                }
            }
            return Utils.truncate(Utils.stringify(summary), 900);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static boolean isSensitiveKey(String key) {
        String lower = key == null ? "" : key.toLowerCase(Locale.ROOT);
        for (String hint : SENSITIVE_KEY_HINTS) {
            if (lower.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    private String issuerForToken() {
        return configuredIssuer.isBlank() ? "plugento" : configuredIssuer;
    }

    private static String trimTrailingSlash(String value) {
        String out = value;
        while (out.endsWith("/")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    private static boolean audienceMatches(Object aud, String expected) {
        if (aud == null) {
            return false;
        }
        if (aud instanceof Iterable<?> iterable) {
            for (Object item : iterable) {
                if (expected.equals(String.valueOf(item))) {
                    return true;
                }
            }
            return false;
        }
        if (aud instanceof List<?> list) {
            return list.stream().anyMatch(item -> expected.equals(String.valueOf(item)));
        }
        return expected.equals(String.valueOf(aud));
    }

    private static long asLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (RuntimeException e) {
            return -1L;
        }
    }

    /** 决策/过期/取消事务提交后再唤醒等待中的工具调用，避免网关在事务可见前读到旧状态。 */
    private void decideGate(long runId, long stepId, boolean approve) {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            confirmationGate.decide(runId, stepId, approve);
                        }
                    });
        } else {
            confirmationGate.decide(runId, stepId, approve);
        }
    }

    private AgentAuthProposalRow requireProposal(long workspaceId, long proposalId) {
        return proposalMapper.findById(proposalId, workspaceId)
                .orElseThrow(() -> new NotFoundException("按次授权提案不存在：" + proposalId));
    }

    private void audit(long workspaceId, Long actorId, String username, String displayName, String role,
            String action, String description, String targetType, String targetId, String errorMessage,
            Map<String, Object> detail) {
        try {
            auditLogApi.record(new AuditLogApi.AuditLogEntry(workspaceId, actorId, username, displayName, role,
                    action, description, null, null, targetType, targetId, 200, true, errorMessage, null,
                    Utils.stringifyOrFallback(detail, "{}"), null, null));
        } catch (RuntimeException e) {
            log.warn("记录 Agent 身份审计失败（{}）：{}", action, Utils.errorMessage(e, 200));
        }
    }

    private static Map<String, Object> proposalSnapshot(AgentAuthProposalRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("proposalId", row.id);
        out.put("runId", row.runId);
        out.put("sessionId", row.sessionId);
        out.put("agentProfileId", row.agentProfileId);
        out.put("toolName", row.toolName);
        out.put("operationSummary", row.operationSummary);
        out.put("argumentsHash", row.argumentsHash);
        out.put("argumentsSummary", row.argumentsSummary);
        out.put("delegationJson", row.delegationJson);
        out.put("expiresAt", row.expiresAt == null ? null : row.expiresAt.toString());
        return out;
    }

    private static Map<String, Object> identitySnapshot(AgentIdentityRow row) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.id);
        out.put("subjectType", row.subjectType);
        out.put("subjectId", row.subjectId);
        out.put("subjectName", row.subjectName);
        out.put("kid", row.kid);
        out.put("algorithm", row.algorithm);
        out.put("status", row.status);
        return out;
    }

    private static Map<String, Object> policySnapshot(PolicyView view) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", view.id());
        out.put("name", view.name());
        out.put("toolPattern", view.toolPattern());
        out.put("agentProfileId", view.agentProfileId());
        out.put("enabled", view.enabled());
        return out;
    }

    private static IdentityView toView(AgentIdentityRow row) {
        return new IdentityView(row.id, row.workspaceId, row.subjectType,
                row.subjectId == null ? 0 : row.subjectId, row.subjectName == null ? "" : row.subjectName,
                row.kid, row.algorithm, row.publicKeyJwk, row.status, row.createdAt, row.rotatedAt,
                row.retiredAt, row.lastUsedAt);
    }

    private static PolicyView toView(AgentAuthPolicyRow row) {
        return new PolicyView(row.id, row.workspaceId, row.name, row.toolPattern,
                row.agentProfileId == null ? 0 : row.agentProfileId,
                row.enabled == null || row.enabled, row.createdBy == null ? 0 : row.createdBy,
                row.createdAt, row.updatedAt);
    }

    private static ProposalView toView(AgentAuthProposalRow row) {
        return new ProposalView(row.id, row.workspaceId, row.runId, row.sessionId,
                row.stepId == null ? 0 : row.stepId, row.agentProfileId, row.userId, row.toolName,
                row.operationSummary, row.argumentsHash, row.argumentsSummary, row.status, row.delegationJson,
                row.tokenPrefix, row.tokenExpiresAt, row.decidedBy, row.decidedAt, row.consumedAt,
                row.expiresAt, row.createdAt);
    }
}
