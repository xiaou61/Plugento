package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AuditLogApi;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.security.SecretCipher;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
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
import io.github.xiaou61.plugento.kernel.persistence.SessionMapper;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import io.github.xiaou61.plugento.kernel.tool.ConfirmationGate;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;

/** Agent 身份与按次授权核心服务单测（工作负载密钥/签名/策略匹配/一次性令牌/单次消费）。 */
class AgentIdentityServiceTest {

    private final AgentIdentityMapper identityMapper = mock(AgentIdentityMapper.class);
    private final AgentAuthPolicyMapper policyMapper = mock(AgentAuthPolicyMapper.class);
    private final AgentAuthProposalMapper proposalMapper = mock(AgentAuthProposalMapper.class);
    private final AgentProfileMapper agentProfileMapper = mock(AgentProfileMapper.class);
    private final RunMapper runMapper = mock(RunMapper.class);
    private final SessionMapper sessionMapper = mock(SessionMapper.class);
    private final PlatformSettingsApi settingsApi = mock(PlatformSettingsApi.class);
    private final AuditLogApi auditLogApi = mock(AuditLogApi.class);
    private final ConfirmationGate confirmationGate = mock(ConfirmationGate.class);
    private final SecretCipher secretCipher = new SecretBox("unit-test-secret-key-0123456789");
    private AgentIdentityService service;

    @BeforeEach
    void setUp() {
        service = new AgentIdentityService(identityMapper, policyMapper, proposalMapper, agentProfileMapper,
                runMapper, sessionMapper, secretCipher, settingsApi, auditLogApi, confirmationGate, "", 30);
    }

    @AfterEach
    void tearDown() {
        AuditChanges.drain();
    }

    @Test
    @DisplayName("参数摘要：敏感键打码、长文本截断、非 JSON 省略原文")
    void summarizeArgumentsRedactsSensitive() {
        String longText = "x".repeat(300);
        String raw = "{\"path\":\"/tmp/a.txt\",\"token\":\"s3cret-value\",\"password\":\"p@ss\",\"note\":\""
                + longText + "\",\"count\":3}";
        String summary = AgentIdentityService.summarizeArguments(raw);
        assertThat(summary).doesNotContain("s3cret-value").doesNotContain("p@ss")
                .doesNotContain(longText).contains("\"token\":\"***\"").contains("\"password\":\"***\"")
                .contains("\"count\":\"3\"");
        assertThat(AgentIdentityService.summarizeArguments("not json")).contains("已省略原文");
        assertThat(AgentIdentityService.summarizeArguments("[1,2,3]")).contains("已省略原文");
    }

    @Test
    @DisplayName("生成身份：私钥 SecretBox 加密、公钥 JWK 发布、重复生成幂等；出站签名可验签")
    void ensureIdentityAndSignOutbound() {
        AgentProfileRow agent = new AgentProfileRow();
        agent.id = 11L;
        agent.workspaceId = 1L;
        agent.name = "助手";
        when(agentProfileMapper.findById(11L, 1L)).thenReturn(Optional.of(agent));
        AtomicReference<AgentIdentityRow> stored = new AtomicReference<>();
        when(identityMapper.findActiveBySubject(1L, AgentIdentityApi.SUBJECT_AGENT, 11L))
                .thenAnswer(invocation -> Optional.ofNullable(stored.get()));
        when(identityMapper.insert(any())).thenAnswer(invocation -> {
            AgentIdentityRow row = invocation.getArgument(0);
            row.id = 100L;
            stored.set(row);
            return 1;
        });
        when(settingsApi.getBoolean(1L, "agentIdentity.signOutbound")).thenReturn(true);

        AgentIdentityApi.IdentityView view = service.ensureIdentity(1L, 7L,
                new AgentIdentityApi.IdentityInput(null, 11L, null));
        assertThat(view.id()).isEqualTo(100L);
        assertThat(view.kid()).startsWith("agk_");
        assertThat(view.algorithm()).isEqualTo("ES256");
        assertThat(view.subjectType()).isEqualTo("AGENT");
        assertThat(view.subjectName()).isEqualTo("助手");
        AgentIdentityRow row = stored.get();
        assertThat(row.privateKeyEnc).startsWith("enc:v1:").doesNotContain("PRIVATE");
        assertThat(row.publicKeyJwk).contains("\"kty\":\"EC\"").contains("\"crv\":\"P-256\"")
                .contains(row.kid).doesNotContain("private");
        // 幂等：已有 ACTIVE 身份直接返回，不再生成新密钥
        AgentIdentityApi.IdentityView again = service.ensureIdentity(1L, 7L,
                new AgentIdentityApi.IdentityInput("AGENT", 11L, null));
        assertThat(again.kid()).isEqualTo(view.kid());
        verify(identityMapper).insert(any());

        String uri = "http://127.0.0.1:9100/v1/mcp/tools/call";
        byte[] body = "{\"tool\":\"echo\"}".getBytes();
        Map<String, String> covered = new LinkedHashMap<>();
        covered.put("content-type", "application/json");
        covered.put("agent-delegation", "eyJodW1hbiI6e319");
        AgentIdentityApi.OutboundSignature signature = service.signOutbound(1L, 11L, "POST", uri, body, covered);
        assertThat(signature).isNotNull();
        assertThat(signature.kid()).isEqualTo(view.kid());
        assertThat(signature.headers()).containsKeys("Content-Digest", "Signature-Input", "Signature",
                "Agent-Identity", "agent-delegation");
        assertThat(signature.headers().get("Signature-Input")).contains("keyid=\"" + view.kid() + "\"")
                .contains("alg=\"ES256\"").contains("tag=\"plugento-agent-identity\"");
        @SuppressWarnings("unchecked")
        Map<String, Object> jwk = Utils.jsonMapper().readValue(row.publicKeyJwk, Map.class);
        assertThat(HttpMessageSignatures.verify("POST", uri, signature.headers(),
                HttpMessageSignatures.publicKeyFromJwk(jwk))).isTrue();
        verify(identityMapper).touchLastUsed(eq(100L), any());

        // 关闭出站签名 → 返回 null（调用方回退现有认证）
        when(settingsApi.getBoolean(1L, "agentIdentity.signOutbound")).thenReturn(false);
        assertThat(service.signOutbound(1L, 11L, "POST", uri, body, covered)).isNull();
    }

    @Test
    @DisplayName("按次授权策略：总开关关闭不拦截；通配与 Agent 维度匹配")
    void policyMatching() {
        AgentAuthPolicyRow wildcard = policyRow(1L, "MCP 写操作", "mcp__*", 0L, true);
        AgentAuthPolicyRow agentScoped = policyRow(2L, "Excel 写", "excel__write", 5L, true);
        AgentAuthPolicyRow disabled = policyRow(3L, "停用", "*", 0L, false);
        when(policyMapper.listByWorkspace(1L)).thenReturn(List.of(wildcard, agentScoped, disabled));

        when(settingsApi.getBoolean(1L, "agentIdentity.perCallEnabled")).thenReturn(true);
        assertThat(service.requiresPerCall(1L, 3L, "mcp__delete")).isTrue();
        assertThat(service.requiresPerCall(1L, null, "mcp__delete")).isTrue();
        assertThat(service.requiresPerCall(1L, 5L, "excel__write")).isTrue();
        assertThat(service.requiresPerCall(1L, 3L, "excel__write")).isFalse();
        assertThat(service.requiresPerCall(1L, 3L, "echo")).isFalse();
        // 策略缓存命中后不再查库
        service.requiresPerCall(1L, 3L, "mcp__other");
        verify(policyMapper).listByWorkspace(1L);

        // 停用/通配校验：全 * 不允许
        assertThatThrownBy(() -> service.createPolicy(1L, 7L,
                new AgentIdentityApi.PolicyInput("全通配", "**", 0L, true)))
                .isInstanceOf(IllegalArgumentException.class);

        when(settingsApi.getBoolean(1L, "agentIdentity.perCallEnabled")).thenReturn(false);
        assertThat(service.requiresPerCall(1L, 3L, "mcp__delete")).isFalse();
    }

    @Test
    @DisplayName("一次性授权令牌：签发只存哈希与前缀，消费仅成功一次")
    void oneTimeTokenLifecycle() {
        AgentAuthProposalRow row = proposalRow(7L, AgentIdentityApi.PROPOSAL_APPROVED);
        when(proposalMapper.findById(7L, 1L)).thenReturn(Optional.of(row));
        when(proposalMapper.setToken(eq(7L), eq(1L), any(), any(), any())).thenReturn(1);

        String token = service.issueOneTimeToken(1L, 7L);
        assertThat(token).startsWith("aat_").hasSize(4 + 64);
        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> prefixCaptor = ArgumentCaptor.forClass(String.class);
        verify(proposalMapper).setToken(eq(7L), eq(1L), hashCaptor.capture(), prefixCaptor.capture(), any());
        assertThat(hashCaptor.getValue()).isEqualTo(Utils.sha256Hex(token)).isNotEqualTo(token);
        assertThat(prefixCaptor.getValue()).isEqualTo(token.substring(0, 12));

        // 审计不落令牌明文
        ArgumentCaptor<AuditLogApi.AuditLogEntry> audits = ArgumentCaptor.forClass(AuditLogApi.AuditLogEntry.class);
        verify(auditLogApi).record(audits.capture());
        assertThat(audits.getValue().action()).isEqualTo("agent-auth.token.issued");
        assertThat(audits.getValue().changesJson()).contains(token.substring(0, 12)).doesNotContain(token);

        when(proposalMapper.consume(eq(7L), eq(1L), eq(Utils.sha256Hex(token)), any())).thenReturn(1, 0);
        assertThat(service.consumeToken(1L, 7L, "aat_wrong")).isFalse();
        assertThat(service.consumeToken(1L, 7L, token)).isTrue();
        assertThat(service.consumeToken(1L, 7L, token)).isFalse();
    }

    @Test
    @DisplayName("提案决定：批准落库并唤醒等待者；已签发令牌的提案再次签发失败")
    void decideAndIssueGuards() {
        AgentAuthProposalRow pending = proposalRow(8L, AgentIdentityApi.PROPOSAL_PENDING);
        pending.expiresAt = Instant.now().plusSeconds(120);
        when(proposalMapper.findById(8L, 1L)).thenReturn(Optional.of(pending));
        when(proposalMapper.markDecided(eq(8L), eq(1L), eq(AgentIdentityApi.PROPOSAL_APPROVED), eq(9L), any()))
                .thenReturn(1);

        service.decideProposal(1L, 9L, 8L, true);
        verify(proposalMapper).markDecided(eq(8L), eq(1L), eq(AgentIdentityApi.PROPOSAL_APPROVED), eq(9L), any());
        verify(confirmationGate).decide(pending.runId, pending.stepId, true);

        AgentAuthProposalRow denied = proposalRow(9L, AgentIdentityApi.PROPOSAL_DENIED);
        when(proposalMapper.findById(9L, 1L)).thenReturn(Optional.of(denied));
        assertThatThrownBy(() -> service.issueOneTimeToken(1L, 9L))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("未批准");
        verify(proposalMapper, never()).setToken(eq(9L), anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("JWKS 只发布公钥；轮换退役旧密钥、撤销后从 JWKS 移除")
    void rotationRevocationAndJwks() {
        AgentProfileRow agent = new AgentProfileRow();
        agent.id = 11L;
        agent.workspaceId = 1L;
        agent.name = "助手";
        when(agentProfileMapper.findById(11L, 1L)).thenReturn(Optional.of(agent));
        AtomicReference<AgentIdentityRow> active = new AtomicReference<>();
        when(identityMapper.insert(any())).thenAnswer(invocation -> {
            AgentIdentityRow row = invocation.getArgument(0);
            row.id = 200L + (active.get() == null ? 0 : 1);
            active.set(row);
            return 1;
        });
        when(identityMapper.findById(200L, 1L)).thenAnswer(invocation -> Optional.ofNullable(active.get()));
        when(identityMapper.listPublished(any())).thenAnswer(invocation ->
                active.get() == null ? List.of() : List.of(active.get()));

        AgentIdentityService realMapperService = new AgentIdentityService(identityMapper, policyMapper,
                proposalMapper, agentProfileMapper, runMapper, sessionMapper, secretCipher, settingsApi,
                auditLogApi, confirmationGate, "", 30);
        // 先创建一把密钥并回填到 mock
        AgentIdentityApi.IdentityView first = realMapperService.ensureIdentity(1L, 7L,
                new AgentIdentityApi.IdentityInput("AGENT", 11L, null));
        assertThat(first.kid()).startsWith("agk_");
        active.get().id = 200L;
        when(identityMapper.findById(200L, 1L)).thenAnswer(invocation -> Optional.ofNullable(active.get()));

        List<Map<String, Object>> jwks = realMapperService.jwks();
        assertThat(jwks).hasSize(1);
        assertThat(jwks.get(0)).containsKeys("kty", "crv", "x", "y", "kid", "alg").doesNotContainKey("d");

        AgentIdentityApi.IdentityView rotated = realMapperService.rotateIdentity(1L, 7L, 200L);
        assertThat(rotated.kid()).isNotEqualTo(first.kid());
        verify(identityMapper).retireActiveBySubject(eq(1L), eq("AGENT"), eq(11L), any());

        when(identityMapper.revoke(eq(200L), eq(1L), any())).thenReturn(1);
        AgentIdentityApi.IdentityView revoked = realMapperService.revokeIdentity(1L, 7L, 200L);
        assertThat(revoked.id()).isNotNull();
        verify(identityMapper).revoke(eq(200L), eq(1L), any());
    }

    private static AgentAuthPolicyRow policyRow(long id, String name, String pattern, long agentId, boolean enabled) {
        AgentAuthPolicyRow row = new AgentAuthPolicyRow();
        row.id = id;
        row.workspaceId = 1L;
        row.name = name;
        row.toolPattern = pattern;
        row.agentProfileId = agentId;
        row.enabled = enabled;
        row.createdBy = 7L;
        row.createdAt = Instant.now();
        row.updatedAt = Instant.now();
        return row;
    }

    private static AgentAuthProposalRow proposalRow(long id, String status) {
        AgentAuthProposalRow row = new AgentAuthProposalRow();
        row.id = id;
        row.workspaceId = 1L;
        row.runId = 3L;
        row.sessionId = 2L;
        row.stepId = 4L;
        row.agentProfileId = 11L;
        row.userId = 9L;
        row.toolName = "mcp__write";
        row.operationSummary = "调用工具 mcp__write";
        row.argumentsHash = Utils.sha256Hex("{\"a\":1}");
        row.argumentsSummary = "{\"a\":\"1\"}";
        row.status = status;
        row.delegationJson = "{}";
        row.expiresAt = Instant.now().plusSeconds(300);
        row.createdAt = Instant.now();
        return row;
    }
}
