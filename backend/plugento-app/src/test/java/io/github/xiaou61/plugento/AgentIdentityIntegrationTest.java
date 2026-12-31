package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.identity.AgentIdentityApi;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Agent 身份与按次授权（ADR-0104）端到端：
 * 工作负载密钥/JWKS/轮换/撤销、按次授权提案 → 确认 → 一次性令牌 → 消费（含拒绝分支）、委托链、
 * OAuth Token Exchange（RFC 8693）与可选 AAuth 兼容 agent_token。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AgentIdentityIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN = "agent-identity-test-plugin";
    private static final String WRITE = PLUGIN + "__write";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    AgentIdentityApi agentIdentityApi;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Queue<Function<ModelRequest, ModelChunk>> script = new ConcurrentLinkedQueue<>();
    private final AtomicInteger writeCalls = new AtomicInteger();

    @BeforeEach
    void setUp() {
        script.clear();
        writeCalls.set(0);
        toolRegistry.register(PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(WRITE, "写入文件", "{\"type\":\"object\"}", false, false, PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                writeCalls.incrementAndGet();
                return new ToolResult(null, "written ok", false, List.of());
            }
        });
        slotRegistry.register(SlotType.MODEL_PROVIDER, "agent-identity-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, java.util.function.Consumer<ModelChunk> onChunk) {
                        Function<ModelRequest, ModelChunk> step = script.poll();
                        if (step == null) {
                            onChunk.accept(new ModelChunk("完成", List.of(), true, 1, 1));
                            return;
                        }
                        onChunk.accept(step.apply(request));
                    }
                });
    }

    @AfterEach
    void tearDown() {
        toolRegistry.unregister(PLUGIN);
        jdbcTemplate.update("DELETE FROM agent_auth_proposals WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM agent_auth_policies WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM agent_identities WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM oauth_access_tokens WHERE workspace_id = 1 AND delegation_json IS NOT NULL");
        jdbcTemplate.update("DELETE FROM oauth_clients WHERE workspace_id = 1 AND name = 'Token Exchange 测试'");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key LIKE 'agentIdentity.%'");
    }

    @Test
    @DisplayName("工作负载身份：生成 → JWKS/元数据公开 → 轮换 → 撤销（旧密钥保留期内可验签）与审计")
    void identityLifecycleJwksAndMetadata() throws Exception {
        String admin = login();
        long agentId = createAgent(admin);
        try {
            HttpResponse<String> created = send("POST", "/api/v1/admin/agent-identities",
                    Map.of("subjectType", "AGENT", "subjectId", agentId), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode identity = JSON.readTree(created.body());
            String kid = identity.path("kid").asText();
            assertThat(kid).startsWith("agk_");
            assertThat(identity.path("status").asText()).isEqualTo("ACTIVE");
            assertThat(identity.path("algorithm").asText()).isEqualTo("ES256");
            assertThat(identity.path("publicKeyJwk").asText()).contains("\"kty\":\"EC\"").contains("\"crv\":\"P-256\"")
                    .doesNotContain("private");
            assertThat(created.body()).doesNotContain("privateKey");

            // 幂等：再次生成返回同一 kid
            JsonNode again = JSON.readTree(send("POST", "/api/v1/admin/agent-identities",
                    Map.of("subjectType", "AGENT", "subjectId", agentId), admin).body());
            assertThat(again.path("kid").asText()).isEqualTo(kid);

            // 公开 JWKS 与元数据无需登录
            HttpResponse<String> jwks = send("GET", "/.well-known/agent-jwks.json", null, null);
            assertThat(jwks.statusCode()).as(jwks.body()).isEqualTo(200);
            assertThat(jwks.body()).contains(kid).doesNotContain("private").doesNotContain("\"d\"");
            HttpResponse<String> metadata = send("GET", "/.well-known/agent-identity.json", null, null);
            assertThat(metadata.statusCode()).as(metadata.body()).isEqualTo(200);
            JsonNode meta = JSON.readTree(metadata.body());
            assertThat(meta.path("jwksUri").asText()).endsWith("/.well-known/agent-jwks.json");
            assertThat(meta.path("tokenExchangeGrantType").asText())
                    .isEqualTo("urn:ietf:params:oauth:grant-type:token-exchange");
            assertThat(meta.path("aauthCompatSupported").asBoolean()).isTrue();
            assertThat(meta.path("coveredComponents").toString()).contains("@method").contains("content-digest");

            // 轮换：新 kid 生效，旧密钥 RETIRED 仍在 JWKS 保留期内
            HttpResponse<String> rotated = send("POST", "/api/v1/admin/agent-identities/" + identity.path("id").asLong()
                    + "/rotate", null, admin);
            assertThat(rotated.statusCode()).as(rotated.body()).isEqualTo(200);
            String newKid = JSON.readTree(rotated.body()).path("kid").asText();
            assertThat(newKid).isNotEqualTo(kid).startsWith("agk_");
            assertThat(send("GET", "/.well-known/agent-jwks.json", null, null).body())
                    .contains(kid).contains(newKid);

            // 撤销新身份：撤销的密钥不再发布
            long newId = JSON.readTree(rotated.body()).path("id").asLong();
            HttpResponse<String> revoked = send("POST", "/api/v1/admin/agent-identities/" + newId + "/revoke",
                    null, admin);
            assertThat(revoked.statusCode()).as(revoked.body()).isEqualTo(200);
            assertThat(JSON.readTree(revoked.body()).path("status").asText()).isEqualTo("REVOKED");
            assertThat(send("GET", "/.well-known/agent-jwks.json", null, null).body())
                    .doesNotContain(newKid).contains(kid);

            JsonNode ensureLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=agent-identity.ensure", null, admin).body());
            assertThat(ensureLogs.path("items").toString()).contains("agent-identity.ensure");
            JsonNode rotateLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=agent-identity.rotate", null, admin).body());
            assertThat(rotateLogs.path("items").toString()).contains("agent-identity.rotate");
            JsonNode revokeLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=agent-identity.revoke", null, admin).body());
            assertThat(revokeLogs.path("items").toString()).contains("agent-identity.revoke");
        } finally {
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("按次授权：策略命中 → 提案（参数脱敏）→ 用户确认 → 一次性令牌签发与消费 → 委托链/审计/Trace；拒绝分支不执行")
    void perCallAuthorizationApproveAndDeny() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of(
                "agentIdentity.perCallEnabled", true,
                "agentIdentity.proposalTimeoutSeconds", 120)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> policyResp = send("POST", "/api/v1/admin/agent-identities/policies",
                Map.of("name", "写操作按次授权", "toolPattern", PLUGIN + "__*", "agentProfileId", 0, "enabled", true),
                admin);
        assertThat(policyResp.statusCode()).as(policyResp.body()).isEqualTo(200);
        long policyId = JSON.readTree(policyResp.body()).path("id").asLong();

        long agentId = createAgent(admin);
        long sessionId = createSession(admin, agentId);
        try {
            // 1) 批准分支：decision 接口
            script.add(req -> new ModelChunk("", List.of(new ToolCall("c1", WRITE,
                    "{\"path\":\"report.md\",\"token\":\"s3cret-value\"}")), true, 2, 1));
            script.add(req -> new ModelChunk("已写入 report.md", List.of(), true, 3, 2));
            long runId = startRun(admin, sessionId, "把结果写到 report.md");
            JsonNode proposal = awaitPendingProposal(admin, runId);
            long proposalId = proposal.path("id").asLong();
            assertThat(proposal.path("toolName").asText()).isEqualTo(WRITE);
            assertThat(proposal.path("argumentsSummary").asText()).contains("\"token\":\"***\"")
                    .doesNotContain("s3cret-value");
            assertThat(proposal.path("argumentsHash").asText()).hasSize(64);
            assertThat(proposal.path("operationSummary").asText()).contains("调用工具").contains(WRITE);
            assertThat(proposal.path("delegationJson").asText()).contains("\"human\"").contains("\"session\"")
                    .contains("\"agent\"").contains("\"tool\"");
            assertThat(writeCalls.get()).isZero();

            HttpResponse<String> decided = send("POST", "/api/v1/agent-authorizations/" + proposalId + "/decision",
                    Map.of("approve", true), admin);
            assertThat(decided.statusCode()).as(decided.body()).isEqualTo(200);
            assertThat(JSON.readTree(decided.body()).path("status").asText()).isEqualTo("APPROVED");
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
            assertThat(writeCalls.get()).isEqualTo(1);

            JsonNode consumed = JSON.readTree(send("GET", "/api/v1/agent-authorizations/" + proposalId, null, admin)
                    .body());
            assertThat(consumed.path("status").asText()).isEqualTo("CONSUMED");
            assertThat(consumed.path("tokenPrefix").asText()).startsWith("aat_");
            assertThat(consumed.path("tokenHash").isMissingNode() || consumed.path("tokenHash").isNull()).isTrue();
            assertThat(consumed.path("consumedAt").asText()).isNotBlank();

            // 一次性令牌不可重复消费/重复签发
            assertThat(agentIdentityApi.consumeToken(1L, proposalId, "aat_invalid")).isFalse();
            org.assertj.core.api.Assertions.assertThatThrownBy(
                    () -> agentIdentityApi.issueOneTimeToken(1L, proposalId))
                    .isInstanceOf(IllegalStateException.class);

            // 委托链（人 → 会话 → Agent → 工具）
            HttpResponse<String> chain = send("GET", "/api/v1/runs/" + runId + "/delegation", null, admin);
            assertThat(chain.statusCode()).as(chain.body()).isEqualTo(200);
            JsonNode chainNode = JSON.readTree(chain.body());
            assertThat(chainNode.path("agentProfileId").asLong()).isEqualTo(agentId);
            assertThat(chainNode.path("sessionId").asLong()).isEqualTo(sessionId);
            assertThat(chainNode.path("humanUserId").asLong()).isPositive();
            assertThat(chainNode.path("tools").toString()).contains(WRITE).contains("CONSUMED");

            // 审计与 Trace
            for (String action : List.of("agent-auth.proposal.created", "agent-auth.approved",
                    "agent-auth.token.issued", "agent-auth.token.consumed")) {
                JsonNode logs = JSON.readTree(send("GET",
                        "/api/v1/admin/audit-logs?page=1&size=20&action=" + action, null, admin).body());
                assertThat(logs.path("items").toString()).as("审计动作 " + action).contains(action);
            }
            awaitTraceEvent(runId, "authorization.required");
            awaitTraceEvent(runId, "authorization.token.issued");
            awaitTraceEvent(runId, "authorization.token.consumed");
            Integer spanCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM trace_spans WHERE run_id = ? AND tool_name = ? AND attributes_json LIKE '%perCallAuthorization%'",
                    Integer.class, runId, WRITE);
            assertThat(spanCount).isNotNull().isGreaterThan(0);

            // 2) 拒绝分支：工作台既有 /runs/{runId}/confirm 链路也会落定提案（IM 确认同用该入口）
            script.add(req -> new ModelChunk("", List.of(new ToolCall("c2", WRITE, "{\"path\":\"deny.md\"}")), true, 2, 1));
            script.add(req -> new ModelChunk("已取消写入", List.of(), true, 3, 2));
            long deniedRun = startRun(admin, sessionId, "这次不要写");
            JsonNode denyProposal = awaitPendingProposal(admin, deniedRun);
            HttpResponse<String> confirm = send("POST", "/api/v1/runs/" + deniedRun + "/confirm",
                    Map.of("stepId", denyProposal.path("stepId").asLong(), "approve", false), admin);
            assertThat(confirm.statusCode()).as(confirm.body()).isEqualTo(204);
            assertThat(awaitRun(admin, deniedRun)).isEqualTo("COMPLETED");
            assertThat(writeCalls.get()).isEqualTo(1);
            JsonNode deniedView = JSON.readTree(send("GET",
                    "/api/v1/agent-authorizations/" + denyProposal.path("id").asLong(), null, admin).body());
            assertThat(deniedView.path("status").asText()).isEqualTo("DENIED");
            JsonNode deniedLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=agent-auth.denied", null, admin).body());
            assertThat(deniedLogs.path("items").toString()).contains("agent-auth.denied");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/admin/agent-identities/policies/" + policyId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("OAuth Token Exchange（RFC 8693）：subject_token → 收窄 scope 新令牌；AAuth 兼容 actor_token 默认可选关闭")
    void tokenExchangeAndOptionalAauthCompat() throws Exception {
        String admin = login();
        HttpResponse<String> createdClient = send("POST", "/api/v1/admin/oauth-clients",
                Map.of("name", "Token Exchange 测试", "scopes", List.of("chat", "sessions")), admin);
        assertThat(createdClient.statusCode()).as(createdClient.body()).isEqualTo(200);
        JsonNode clientCreated = JSON.readTree(createdClient.body());
        long clientRowId = clientCreated.path("client").path("id").asLong();
        String clientId = clientCreated.path("client").path("clientId").asText();
        String clientSecret = clientCreated.path("clientSecret").asText();
        long agentId = createAgent(admin);
        try {
            HttpResponse<String> baseToken = send("POST", "/api/v1/oauth/token",
                    Map.of("grant_type", "client_credentials", "client_id", clientId, "client_secret", clientSecret,
                            "scope", "chat"), null);
            assertThat(baseToken.statusCode()).as(baseToken.body()).isEqualTo(200);
            String subjectToken = JSON.readTree(baseToken.body()).path("access_token").asText();
            assertThat(subjectToken).startsWith("oat_");

            Map<String, Object> exchange = new LinkedHashMap<>();
            exchange.put("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange");
            exchange.put("client_id", clientId);
            exchange.put("client_secret", clientSecret);
            exchange.put("subject_token", subjectToken);
            exchange.put("subject_token_type", "urn:ietf:params:oauth:token-type:access_token");
            exchange.put("audience", "mcp-gateway");
            exchange.put("scope", "chat");
            HttpResponse<String> exchanged = send("POST", "/api/v1/oauth/token", exchange, null);
            assertThat(exchanged.statusCode()).as(exchanged.body()).isEqualTo(200);
            JsonNode exchangeNode = JSON.readTree(exchanged.body());
            String exchangedToken = exchangeNode.path("access_token").asText();
            assertThat(exchangedToken).startsWith("oat_").isNotEqualTo(subjectToken);
            assertThat(exchangeNode.path("issued_token_type").asText())
                    .isEqualTo("urn:ietf:params:oauth:token-type:access_token");
            assertThat(exchangeNode.path("token_type").asText()).isEqualTo("Bearer");
            assertThat(exchangeNode.path("scope").asText()).isEqualTo("chat");
            assertThat(exchangeNode.path("agent_token").isMissingNode()
                    || exchangeNode.path("agent_token").isNull()).isTrue();
            // 新令牌可作为 Bearer 调用开放平台接口（/api/v1/auth/me 免 scope）；委托记录落库
            HttpResponse<String> me = sendBearer("GET", "/api/v1/auth/me", exchangedToken);
            assertThat(me.statusCode()).as(me.body()).isEqualTo(200);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT delegation_json FROM oauth_access_tokens WHERE token_hash IS NOT NULL AND delegation_json LIKE '%mcp-gateway%' ORDER BY id DESC LIMIT 1",
                    String.class)).contains("\"grantType\":\"urn:ietf:params:oauth:grant-type:token-exchange\"")
                    .contains("\"scopes\":[\"chat\"]");

            // scope 越界拒绝
            Map<String, Object> escalate = new LinkedHashMap<>(exchange);
            escalate.put("scope", "knowledge");
            HttpResponse<String> escalated = send("POST", "/api/v1/oauth/token", escalate, null);
            assertThat(escalated.statusCode()).as(escalated.body()).isEqualTo(400);
            assertThat(escalated.body()).contains("scope");

            // actor_token：未开启 AAuth 兼容时拒绝
            String agentToken = agentIdentityApi.issueAgentToken(1L, agentId, "mcp-gateway", 600);
            assertThat(agentToken.split("\\.")).hasSize(3);
            assertThat(agentIdentityApi.verifyAgentToken(agentToken, "mcp-gateway").agentProfileId()).isEqualTo(agentId);
            Map<String, Object> withActor = new LinkedHashMap<>(exchange);
            withActor.put("actor_token", agentToken);
            withActor.put("actor_token_type", "urn:ietf:params:oauth:token-type:jwt");
            HttpResponse<String> rejected = send("POST", "/api/v1/oauth/token", withActor, null);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
            assertThat(rejected.body()).contains("AAuth");

            // 开启 AAuth 兼容：接受 actor_token，并在响应附带 agent_token；requested_token_type=jwt 直接签发 JWT
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("agentIdentity.aauthCompat", true)), admin).statusCode()).isEqualTo(200);
            HttpResponse<String> compat = send("POST", "/api/v1/oauth/token", withActor, null);
            assertThat(compat.statusCode()).as(compat.body()).isEqualTo(200);
            JsonNode compatNode = JSON.readTree(compat.body());
            String extraAgentToken = compatNode.path("agent_token").asText();
            assertThat(extraAgentToken.split("\\.")).hasSize(3);
            assertThat(compatNode.path("agent_token_type").asText()).isEqualTo("urn:aauth:token-type:agent_token");
            assertThat(agentIdentityApi.verifyAgentToken(extraAgentToken, "mcp-gateway").agentProfileId())
                    .isEqualTo(agentId);

            Map<String, Object> asJwt = new LinkedHashMap<>(withActor);
            asJwt.put("requested_token_type", "urn:ietf:params:oauth:token-type:jwt");
            HttpResponse<String> jwtResp = send("POST", "/api/v1/oauth/token", asJwt, null);
            assertThat(jwtResp.statusCode()).as(jwtResp.body()).isEqualTo(200);
            JsonNode jwtNode = JSON.readTree(jwtResp.body());
            assertThat(jwtNode.path("issued_token_type").asText()).isEqualTo("urn:ietf:params:oauth:token-type:jwt");
            assertThat(jwtNode.path("access_token").asText().split("\\.")).hasSize(3);

            JsonNode exchangeLogs = JSON.readTree(send("GET",
                    "/api/v1/admin/audit-logs?page=1&size=20&action=oauth.token.exchange", null, admin).body());
            assertThat(exchangeLogs.path("items").toString()).contains("oauth.token.exchange");
        } finally {
            delete("/api/v1/admin/oauth-clients/" + clientRowId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    private JsonNode awaitPendingProposal(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET",
                    "/api/v1/admin/agent-identities/proposals?status=PENDING&runId=" + runId + "&page=1&size=10",
                    null, admin);
            JsonNode items = JSON.readTree(response.body()).path("items");
            if (items.size() > 0) {
                return items.get(0);
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待按次授权提案超时（run=" + runId + "）");
    }

    private void awaitTraceEvent(long runId, String type) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type = ?", Integer.class, runId, type);
            if (count != null && count > 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待 Trace 事件超时：" + type);
    }

    private long startRun(String admin, long sessionId, String content) throws Exception {
        HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private String awaitRun(String admin, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = send("GET", "/api/v1/runs/" + runId, null, admin);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private long createAgent(String admin) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "身份测试 Agent " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "🔐");
        body.put("systemPrompt", "你是身份测试 Agent");
        body.put("pluginKeys", List.of(PLUGIN));
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = send("POST", "/api/v1/sessions",
                Map.of("title", "身份测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private void delete(String path, String admin) throws Exception {
        send("DELETE", path, null, admin);
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> sendBearer(String method, String path, String bearer) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + bearer)
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
