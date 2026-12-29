package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.knowledge.tools.KnowledgeToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.knowledge.dir=${java.io.tmpdir}/plugento-test/knowledge"
})
@ActiveProfiles("test")
class KnowledgeIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KB_KEY = "supplier-recon-test";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KnowledgeToolProvider knowledgeToolProvider;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final AtomicReference<ModelRequest> lastModelRequest = new AtomicReference<>();

    @BeforeEach
    void scriptedProvider() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-knowledge-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                lastModelRequest.set(request);
                onChunk.accept(new ModelChunk("依据参考知识，A002 金额差异需采购确认 [1]。", List.of(), true, 12, 8));
            }
        });
    }

    @Test
    @DisplayName("知识库：上传解析分块、关键词检索、上下文注入与引用、Embedding 配置与向量重建")
    void knowledgeFlow() throws Exception {
        cleanup();
        HttpServer embedding = mockEmbedding();
        embedding.start();
        String embeddingBase = "http://127.0.0.1:" + embedding.getAddress().getPort() + "/v1";
        try {
            String adminToken = login("admin", "plugento-dev");
            HttpResponse<String> kb = send("POST", "/api/v1/admin/knowledge-bases", Map.of(
                    "key", KB_KEY, "name", "供应商对账知识库", "description", "对账口径与合同条款"), adminToken);
            assertThat(kb.statusCode()).isEqualTo(200);
            assertThat(kb.body()).contains("supplier-recon-test").contains("供应商对账知识库");

            byte[] markdown = ("# 对账口径说明\n\n"
                    + "A002 金额差异超过 50 元需采购确认。\n\n"
                    + "## 缺失处理\n\nA004 右表缺失需供应商补开发票，A006 左表缺失需财务核实入账。\n")
                    .getBytes(StandardCharsets.UTF_8);
            HttpResponse<String> uploaded = upload(adminToken, KB_KEY, "对账口径说明.md", markdown);
            assertThat(uploaded.statusCode()).isEqualTo(200);
            JsonNode doc = JSON.readTree(uploaded.body());
            long docId = doc.get("id").asLong();
            assertThat(doc.get("status").asText()).isEqualTo("PENDING");
            await(() -> "READY_LEXICAL".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM knowledge_documents WHERE id = ?", String.class, docId)), 15_000);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT chunk_count FROM knowledge_documents WHERE id = ?", Integer.class, docId)).isPositive();

            HttpResponse<String> lexicalSearch = send("POST",
                    "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                    Map.of("query", "A002 金额差异", "topK", 3), adminToken);
            assertThat(lexicalSearch.statusCode()).isEqualTo(200);
            assertThat(lexicalSearch.body()).contains("对账口径说明.md").contains("A002");

            HttpResponse<String> session = send("POST", "/api/v1/sessions",
                    Map.of("title", "知识库引用测试"), adminToken);
            long sessionId = JSON.readTree(session.body()).get("id").asLong();
            try {
                lastModelRequest.set(null);
                HttpResponse<String> runResp = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                        Map.of("content", "A002 金额差异怎么处理？"), adminToken);
                assertThat(runResp.statusCode()).isEqualTo(200);
                long runId = JSON.readTree(runResp.body()).get("id").asLong();
                await(() -> lastModelRequest.get() != null, 10_000);
                ChatMessage system = lastModelRequest.get().messages().get(0);
                assertThat(system.role()).isEqualTo("system");
                assertThat(system.content()).contains("【参考知识】").contains("对账口径说明.md").contains("A002 金额差异");
                HttpResponse<String> citations = send("GET", "/api/v1/runs/" + runId + "/citations", null, adminToken);
                assertThat(citations.statusCode()).isEqualTo(200);
                JsonNode citeNodes = JSON.readTree(citations.body());
                assertThat(citeNodes.isArray()).isTrue();
                assertThat(citeNodes.size()).isGreaterThanOrEqualTo(1);
                assertThat(citeNodes.get(0).get("documentName").asText()).isEqualTo("对账口径说明.md");
                assertThat(citations.body()).contains("A002");

                // 配置 Embedding 并重建：状态 READY，向量已写入
                Map<String, Object> embeddingInput = new LinkedHashMap<>();
                embeddingInput.put("name", "测试 Embedding");
                embeddingInput.put("baseUrl", embeddingBase);
                embeddingInput.put("model", "mock-embedding");
                embeddingInput.put("apiKey", "embedding-secret-key");
                HttpResponse<String> saved = send("PUT", "/api/v1/admin/knowledge-embedding", embeddingInput, adminToken);
                assertThat(saved.statusCode()).isEqualTo(200);
                assertThat(saved.body()).contains("\"hasApiKey\":true").doesNotContain("embedding-secret-key");
                HttpResponse<String> reindexed = send("POST",
                        "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents/" + docId + "/reindex",
                        null, adminToken);
                assertThat(reindexed.statusCode()).isEqualTo(200);
                assertThat(JSON.readTree(reindexed.body()).get("status").asText()).isEqualTo("PENDING");
                await(() -> "READY".equals(jdbcTemplate.queryForObject(
                        "SELECT status FROM knowledge_documents WHERE id = ?", String.class, docId)), 15_000);
                await(() -> jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM knowledge_chunks WHERE document_id = ? AND embedding IS NOT NULL",
                        Long.class, docId) > 0, 10_000);
                HttpResponse<String> hybridSearch = send("POST",
                        "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                        Map.of("query", "A006 缺失处理", "topK", 3), adminToken);
                assertThat(hybridSearch.statusCode()).isEqualTo(200);
                assertThat(hybridSearch.body()).contains("对账口径说明.md");

                // 分块预览、Embedding 测试连接与批量重建
                HttpResponse<String> chunks = send("GET",
                        "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents/" + docId + "/chunks", null, adminToken);
                assertThat(chunks.statusCode()).isEqualTo(200);
                JsonNode chunkNodes = JSON.readTree(chunks.body());
                assertThat(chunkNodes.isArray()).isTrue();
                assertThat(chunkNodes.size()).isPositive();
                assertThat(chunkNodes.get(0).path("hasEmbedding").asBoolean()).isTrue();
                HttpResponse<String> embTest = send("POST", "/api/v1/admin/knowledge-embedding/test",
                        Map.of(), adminToken);
                assertThat(embTest.statusCode()).isEqualTo(200);
                assertThat(embTest.body()).contains("\"ok\":true");
                HttpResponse<String> reindexAll = send("POST",
                        "/api/v1/admin/knowledge-bases/" + KB_KEY + "/reindex", null, adminToken);
                assertThat(reindexAll.statusCode()).isEqualTo(200);
                assertThat(reindexAll.body()).contains("\"reindexed\":1");

                // 内置工具：knowledge_search 检索并落引用，memory_save 写入个人长期记忆与审计
                ToolInvocationContext toolContext = new ToolInvocationContext(1L, sessionId, 900001L, "call-1",
                        1L, null, null);
                var searchResult = knowledgeToolProvider.invoke("knowledge_search",
                        "{\"query\":\"A002 金额差异\",\"topK\":3}", toolContext);
                assertThat(searchResult.error()).isFalse();
                assertThat(searchResult.content()).contains("对账口径说明.md").contains("A002");
                var saveResult = knowledgeToolProvider.invoke("memory_save",
                        "{\"title\":\"工具保存记忆\",\"content\":\"A002 需采购确认\"}", toolContext);
                assertThat(saveResult.error()).isFalse();
                assertThat(send("GET", "/api/v1/memory", null, adminToken).body())
                        .contains("工具保存记忆").contains("A002 需采购确认");
                assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'memory.create' "
                                + "AND target_type = 'memory' AND request_json LIKE '%工具保存记忆%'", Long.class))
                        .isPositive();

                // 会话纪要查看与手动刷新
                jdbcTemplate.update("INSERT INTO messages (session_id, role, content, created_at) VALUES (?, 'USER', '旧消息1', NOW(3))", sessionId);
                jdbcTemplate.update("INSERT INTO messages (session_id, role, content, created_at) VALUES (?, 'ASSISTANT', '旧回答1', NOW(3))", sessionId);
                jdbcTemplate.update("INSERT INTO messages (session_id, role, content, created_at) VALUES (?, 'USER', '旧消息2', NOW(3))", sessionId);
                jdbcTemplate.update("INSERT INTO messages (session_id, role, content, created_at) VALUES (?, 'ASSISTANT', '旧回答2', NOW(3))", sessionId);
                HttpResponse<String> refreshed = send("POST", "/api/v1/sessions/" + sessionId + "/summary/refresh",
                        null, adminToken);
                assertThat(refreshed.statusCode()).as(refreshed.body()).isEqualTo(200);
                JsonNode refreshedNode = JSON.readTree(refreshed.body());
                assertThat(refreshedNode.path("summary").asText()).isNotBlank();
                HttpResponse<String> summaryGet = send("GET", "/api/v1/sessions/" + sessionId + "/summary",
                        null, adminToken);
                assertThat(summaryGet.statusCode()).isEqualTo(200);
                assertThat(summaryGet.body()).contains("summary");

                // 长期记忆与会话纪要注入
                HttpResponse<String> memoryCreated = send("POST", "/api/v1/memory", Map.of(
                        "title", "A002 口径", "content", "A002 金额差异超过 50 元必须采购确认", "shared", true), adminToken);
                assertThat(memoryCreated.statusCode()).isEqualTo(200);
                long memoryId = JSON.readTree(memoryCreated.body()).get("id").asLong();
                jdbcTemplate.update("""
                        INSERT INTO session_summaries (session_id, workspace_id, summary, covered_until_message_id, created_at, updated_at)
                        VALUES (?, 1, '此前已确认：A002 需采购复核。', 1, NOW(3), NOW(3))
                        ON DUPLICATE KEY UPDATE summary = VALUES(summary)
                        """, sessionId);
                lastModelRequest.set(null);
                HttpResponse<String> run2 = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                        Map.of("content", "再确认一下处理口径"), adminToken);
                assertThat(run2.statusCode()).isEqualTo(200);
                await(() -> lastModelRequest.get() != null, 10_000);
                String memoryPrompt = lastModelRequest.get().messages().get(0).content();
                assertThat(memoryPrompt).contains("【长期记忆】").contains("A002 金额差异超过 50 元必须采购确认");
                assertThat(memoryPrompt).contains("【会话纪要】").contains("此前已确认：A002 需采购复核。");
                assertThat(send("DELETE", "/api/v1/memory/" + memoryId, null, adminToken).statusCode()).isEqualTo(204);
                assertThat(send("GET", "/api/v1/memory", null, adminToken).body()).doesNotContain("A002 口径");
                jdbcTemplate.update("DELETE FROM session_summaries WHERE session_id = ?", sessionId);

                // Agent 级知识库绑定：[] 不注入，指定 KB_KEY 才注入
                HttpResponse<String> agentCreated = send("POST", "/api/v1/agent-profiles", Map.of(
                        "name", "知识库绑定测试", "systemPrompt", "你是知识库绑定测试助手",
                        "knowledgeBaseKeys", List.of()), adminToken);
                assertThat(agentCreated.statusCode()).isEqualTo(200);
                JsonNode agentNode = JSON.readTree(agentCreated.body());
                long agentId = agentNode.get("id").asLong();
                assertThat(agentNode.path("knowledgeBaseKeys").isArray()).isTrue();
                assertThat(agentNode.path("knowledgeBaseKeys").size()).isZero();
                long noKbSessionId = JSON.readTree(send("POST", "/api/v1/sessions",
                        Map.of("title", "无知识库绑定", "agentProfileId", agentId), adminToken).body())
                        .get("id").asLong();
                long boundSessionId = 0;
                try {
                    lastModelRequest.set(null);
                    assertThat(send("POST", "/api/v1/sessions/" + noKbSessionId + "/runs",
                            Map.of("content", "A002 金额差异怎么处理？"), adminToken).statusCode()).isEqualTo(200);
                    await(() -> lastModelRequest.get() != null, 10_000);
                    assertThat(lastModelRequest.get().messages().get(0).content()).doesNotContain("【参考知识】");

                    HttpResponse<String> bound = send("PATCH", "/api/v1/agent-profiles/" + agentId,
                            Map.of("knowledgeBaseKeys", List.of(KB_KEY)), adminToken);
                    assertThat(bound.statusCode()).isEqualTo(200);
                    assertThat(JSON.readTree(bound.body()).path("knowledgeBaseKeys").toString()).contains(KB_KEY);
                    // 工作台 Agent 目录同步返回绑定，用于会话头部展示
                    HttpResponse<String> catalog = send("GET", "/api/v1/agents", null, adminToken);
                    JsonNode catalogItem = null;
                    for (JsonNode item : JSON.readTree(catalog.body())) {
                        if (item.path("id").asLong() == agentId) {
                            catalogItem = item;
                        }
                    }
                    assertThat(catalogItem).isNotNull();
                    assertThat(catalogItem.path("knowledgeBaseKeys").toString()).contains(KB_KEY);
                    boundSessionId = JSON.readTree(send("POST", "/api/v1/sessions",
                            Map.of("title", "指定知识库绑定", "agentProfileId", agentId), adminToken).body())
                            .get("id").asLong();
                    lastModelRequest.set(null);
                    assertThat(send("POST", "/api/v1/sessions/" + boundSessionId + "/runs",
                            Map.of("content", "A002 金额差异怎么处理？"), adminToken).statusCode()).isEqualTo(200);
                    await(() -> lastModelRequest.get() != null, 10_000);
                    assertThat(lastModelRequest.get().messages().get(0).content())
                            .contains("【参考知识】").contains("对账口径说明.md");
                } finally {
                    if (boundSessionId != 0) {
                        send("DELETE", "/api/v1/sessions/" + boundSessionId, null, adminToken);
                    }
                    send("DELETE", "/api/v1/sessions/" + noKbSessionId, null, adminToken);
                    send("DELETE", "/api/v1/agent-profiles/" + agentId, null, adminToken);
                }

                // 删除文档后不再命中
                assertThat(send("DELETE", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents/" + docId,
                        null, adminToken).statusCode()).isEqualTo(204);
                HttpResponse<String> afterDelete = send("POST",
                        "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                        Map.of("query", "A002 金额差异", "topK", 3), adminToken);
                assertThat(afterDelete.body()).doesNotContain("对账口径说明.md");

                // 平台设置生效：文档大小上限改为 1MB 后拒绝超过 1MB 的文档
                HttpResponse<String> updateLimit = send("PUT", "/api/v1/admin/settings",
                        Map.of("values", Map.of("knowledge.maxDocMB", 1)), adminToken);
                assertThat(updateLimit.statusCode()).isEqualTo(200);
                HttpResponse<String> rejected = upload(adminToken, KB_KEY, "too-big.txt",
                        new byte[1024 * 1024 + 1]);
                assertThat(rejected.statusCode()).isEqualTo(400);
                assertThat(rejected.body()).contains("1MB");
            } finally {
                send("DELETE", "/api/v1/sessions/" + sessionId, null, adminToken);
            }
        } finally {
            embedding.stop(0);
            cleanup();
        }
    }

    private HttpServer mockEmbedding() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            JsonNode node = JSON.readTree(new String(body, StandardCharsets.UTF_8));
            String input = node.path("input").asText("");
            double a = input.contains("A002") ? 1.0 : 0.2;
            double b = input.contains("A006") ? 1.0 : 0.2;
            String resp = "{\"data\":[{\"embedding\":[" + a + "," + b + ",0.3]}]}";
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        return server;
    }

    private void cleanup() {
        try {
            jdbcTemplate.update("DELETE c FROM knowledge_chunks c JOIN knowledge_bases b ON b.id = c.kb_id "
                    + "WHERE b.workspace_id = 1 AND b.kb_key = ?", KB_KEY);
            jdbcTemplate.update("DELETE d FROM knowledge_documents d JOIN knowledge_bases b ON b.id = d.kb_id "
                    + "WHERE b.workspace_id = 1 AND b.kb_key = ?", KB_KEY);
            jdbcTemplate.update("DELETE FROM knowledge_bases WHERE workspace_id = 1 AND kb_key = ?", KB_KEY);
            jdbcTemplate.update("DELETE FROM embedding_profiles WHERE workspace_id = 1 AND name = '测试 Embedding'");
            jdbcTemplate.update("DELETE FROM run_knowledge_citations WHERE document_name_snapshot = '对账口径说明.md'");
            jdbcTemplate.update("DELETE FROM agent_memories WHERE title = 'A002 口径'");
            jdbcTemplate.update("DELETE FROM agent_memories WHERE title = '工具保存记忆'");
            jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name = '知识库绑定测试'");
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 "
                    + "AND setting_key LIKE 'knowledge.%'");
        } catch (RuntimeException ignored) {
            // ignore cleanup failure
        }
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> upload(String token, String kbKey, String fileName, byte[] bytes) throws Exception {
        String boundary = "----knowledge-" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: text/markdown\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/admin/knowledge-bases/" + kbKey + "/documents"))
                .timeout(Duration.ofSeconds(30))
                .header("Cookie", token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(30));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static void await(java.util.function.BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待条件超时");
    }
}
