package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.knowledge.KnowledgeService;
import io.github.xiaou61.plugento.knowledge.tools.KnowledgeToolProvider;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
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

/** 知识库 v2：去重上传、检索模式与判断、评测集、知识缺口、引用过期、Embedding Profile、ACL、访问令牌与 MCP。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.knowledge.dir=${java.io.tmpdir}/plugento-test/knowledge-v2"
})
@ActiveProfiles("test")
class KnowledgeV2IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KB_KEY = "knowledge-v2-test";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KnowledgeToolProvider knowledgeToolProvider;

    @Autowired
    KnowledgeService knowledgeService;

    @Autowired
    AclApi aclApi;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void stubModelProvider() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-knowledge-v2-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        String system = request.messages().isEmpty() ? "" : request.messages().get(0).content();
                        if (system != null && system.contains("证据判断助手")) {
                            StringBuilder json = new StringBuilder("{");
                            for (int i = 0; i < 16; i++) {
                                if (i > 0) {
                                    json.append(',');
                                }
                                json.append('"').append(i).append("\":{\"score\":")
                                        .append(i == 0 ? 9 : 1).append(",\"keywords\":")
                                        .append(i == 0 ? "[\"批次\"]" : "[]").append('}');
                            }
                            json.append('}');
                            onChunk.accept(new ModelChunk(json.toString(), List.of(), true, 20, 10));
                        } else {
                            onChunk.accept(new ModelChunk("依据参考知识回答 [1]。", List.of(), true, 12, 8));
                        }
                    }
                });
    }

    @AfterEach
    void cleanup() {
        try {
            send("DELETE", "/api/v1/admin/knowledge-bases/" + KB_KEY, null, loginOrNull("admin", "plugento-dev"));
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key LIKE 'knowledge.%' "
                    + "OR setting_key = 'features.knowledge'");
            jdbcTemplate.update("DELETE FROM knowledge_api_tokens WHERE name LIKE 'v2-%'");
            jdbcTemplate.update("DELETE FROM knowledge_source_runs WHERE workspace_id = 1");
        } catch (Exception ignored) {
            // cleanup best effort
        }
    }

    @Test
    @DisplayName("知识库 v2：去重、判断/多跳检索、快速评测集、知识缺口、引用过期、Profile 绑定、ACL 与 MCP")
    void knowledgeV2Flow() throws Exception {
        String admin = login("admin", "plugento-dev");
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.knowledge", true)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> kb = send("POST", "/api/v1/admin/knowledge-bases",
                Map.of("key", KB_KEY, "name", "知识库 v2 测试"), admin);
        assertThat(kb.statusCode()).as(kb.body()).isEqualTo(200);
        long kbId = JSON.readTree(kb.body()).get("id").asLong();

        // 1. 上传 + 父段/标题路径 + 重复内容去重
        byte[] markdown = ("# 采购制度\n\nA002 金额差异超过 50 元需采购确认，批次号必须一致。\n\n"
                + "## 供应商补单\n\nA006 缺失需供应商补开票据，批次 B-2026 需复核。\n").getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> first = upload(admin, KB_KEY, "采购制度.md", markdown);
        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        long docId = JSON.readTree(first.body()).get("id").asLong();
        assertThat(JSON.readTree(first.body()).path("duplicated").asBoolean()).isFalse();
        awaitReady(admin, KB_KEY, docId);
        HttpResponse<String> duplicate = upload(admin, KB_KEY, "采购制度-副本.md", markdown);
        assertThat(duplicate.statusCode()).isEqualTo(200);
        JsonNode duplicateNode = JSON.readTree(duplicate.body());
        assertThat(duplicateNode.path("duplicated").asBoolean()).isTrue();
        assertThat(duplicateNode.path("id").asLong()).isEqualTo(docId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_chunks WHERE document_id = ? AND parent_text IS NOT NULL "
                        + "AND heading_path LIKE '%采购制度%'", Long.class, docId)).isPositive();

        // 2. 均衡模式：证据判断生效，调试视图带判断分
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("knowledge.retrievalMode", 1)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> debug = send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "A002 金额差异", "topK", 3, "debug", true), admin);
        assertThat(debug.statusCode()).as(debug.body()).isEqualTo(200);
        JsonNode debugNode = JSON.readTree(debug.body());
        assertThat(debugNode.path("mode").asInt()).isEqualTo(1);
        assertThat(debugNode.path("judgedCount").asInt()).isPositive();
        assertThat(debugNode.path("candidates").size()).isPositive();
        assertThat(debugNode.path("candidates").get(0).path("judgeScore").asDouble()).isGreaterThanOrEqualTo(8);
        assertThat(debugNode.path("candidates").get(0).path("injected").asBoolean()).isTrue();

        // 3. 深度模式：扩展词多跳（判断模型给出关键词「批次」触发第二轮）
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("knowledge.retrievalMode", 2)), admin).statusCode()).isEqualTo(200);
        HttpResponse<String> deep = send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "A002 金额差异", "topK", 3, "debug", true), admin);
        assertThat(deep.statusCode()).as(deep.body()).isEqualTo(200);
        JsonNode deepNode = JSON.readTree(deep.body());
        assertThat(deepNode.path("hops").toString()).contains("批次");

        // 4. 评测集：新建、运行、历史
        HttpResponse<String> evalSet = send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/eval-sets",
                Map.of("name", "金标集", "cases", List.of(Map.of("query", "A002 金额差异", "expectedDocumentName",
                        "采购制度.md"))), admin);
        assertThat(evalSet.statusCode()).as(evalSet.body()).isEqualTo(200);
        long setId = JSON.readTree(evalSet.body()).path("id").asLong();
        HttpResponse<String> run = send("POST",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/eval-sets/" + setId + "/run", null, admin);
        assertThat(run.statusCode()).as(run.body()).isEqualTo(200);
        assertThat(JSON.readTree(run.body()).path("mode").asInt()).isEqualTo(2);
        assertThat(JSON.readTree(run.body()).path("recall").asDouble()).isEqualTo(1.0);
        HttpResponse<String> runs = send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/eval-sets/" + setId + "/runs", null, admin);
        assertThat(JSON.readTree(runs.body()).size()).isEqualTo(1);

        // 5. 知识缺口：工具检索无命中（source=TOOL）→ 缺口榜可见
        ToolInvocationContext toolContext = new ToolInvocationContext(1L, 0L, 900002L, "call-v2", 1L, null, null);
        var missResult = knowledgeToolProvider.invoke("knowledge_search",
                "{\"query\":\"完全不存在zzzqqq\",\"topK\":3}", toolContext);
        assertThat(missResult.content()).contains("未在企业知识库中检索到相关内容");
        HttpResponse<String> gaps = send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/gaps?days=7&limit=20", null, admin);
        assertThat(gaps.body()).contains("完全不存在zzzqqq");

        // 5.1 工作台「问知识库」：成员可见知识库 + SSE 流式问答（delta / citations / done）
        HttpResponse<String> visibleBases = send("GET", "/api/v1/knowledge/bases", null, admin);
        assertThat(visibleBases.statusCode()).as(visibleBases.body()).isEqualTo(200);
        assertThat(visibleBases.body()).contains(KB_KEY);
        HttpResponse<String> ask = send("POST", "/api/v1/knowledge/ask",
                Map.of("question", "A002 金额差异怎么处理？", "kbKeys", List.of(KB_KEY)), admin);
        assertThat(ask.statusCode()).as(ask.body()).isEqualTo(200);
        assertThat(ask.body()).contains("event:delta").contains("event:citations").contains("event:done")
                .contains("采购制度.md");

        // 6. 引用快照 + 过期判断：原文块内容变化后 stale=true
        HttpResponse<String> session = send("POST", "/api/v1/sessions", Map.of("title", "v2 引用"), admin);
        long sessionId = JSON.readTree(session.body()).get("id").asLong();
        try {
            HttpResponse<String> runResp = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "A002 金额差异怎么处理？"), admin);
            long runId = JSON.readTree(runResp.body()).get("id").asLong();
            await(() -> jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM run_knowledge_citations WHERE run_id = ?", Long.class, runId) > 0, 10_000);
            HttpResponse<String> citations = send("GET", "/api/v1/runs/" + runId + "/citations", null, admin);
            JsonNode citeNodes = JSON.readTree(citations.body());
            assertThat(citeNodes.get(0).path("stale").asBoolean()).isFalse();
            jdbcTemplate.update("UPDATE knowledge_chunks SET content_hash = 'changed' WHERE document_id = ? "
                    + "AND ordinal = 0", docId);
            jdbcTemplate.update("UPDATE knowledge_chunks SET content_hash = 'changed' WHERE id = ?",
                    citeNodes.get(0).path("chunkId").asLong());
            HttpResponse<String> staleCitations = send("GET", "/api/v1/runs/" + runId + "/citations", null, admin);
            assertThat(JSON.readTree(staleCitations.body()).get(0).path("stale").asBoolean()).isTrue();
        } finally {
            send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
        }

        // 7. 多 Embedding Profile：新建、绑定知识库、被绑定时禁止删除、解绑后删除
        HttpResponse<String> profile = send("POST", "/api/v1/admin/knowledge-embedding/profiles",
                Map.of("name", "备用向量", "baseUrl", "http://127.0.0.1:9/v1", "model", "mock-embedding"), admin);
        assertThat(profile.statusCode()).as(profile.body()).isEqualTo(200);
        long profileId = JSON.readTree(profile.body()).get("id").asLong();
        HttpResponse<String> bound = send("PATCH", "/api/v1/admin/knowledge-bases/" + KB_KEY,
                Map.of("embeddingProfileId", profileId), admin);
        assertThat(bound.statusCode()).as(bound.body()).isEqualTo(200);
        assertThat(JSON.readTree(bound.body()).path("embeddingProfileId").asLong()).isEqualTo(profileId);
        assertThat(send("DELETE", "/api/v1/admin/knowledge-embedding/profiles/" + profileId, null, admin)
                .statusCode()).isEqualTo(400);
        send("PATCH", "/api/v1/admin/knowledge-bases/" + KB_KEY, Map.of("embeddingProfileId", 0), admin);
        assertThat(send("DELETE", "/api/v1/admin/knowledge-embedding/profiles/" + profileId, null, admin)
                .statusCode()).isEqualTo(204);

        // 8. KB 级 ACL：无条目默认放行；有条目后未命中用户不可见
        long outsider = 9_876_543L;
        assertThat(knowledgeService.listVisibleBases(1L, outsider).stream().map(b -> b.key()).toList())
                .contains(KB_KEY);
        var entry = aclApi.grant(1L, 1L, "knowledge_base", kbId, "USER", "1", "USE", "ALLOW");
        try {
            assertThat(knowledgeService.listVisibleBases(1L, outsider).stream().map(b -> b.key()).toList())
                    .doesNotContain(KB_KEY);
        } finally {
            aclApi.revoke(1L, "knowledge_base", kbId, entry.id());
        }

        // 9. 访问令牌 + MCP：initialize / tools/list / tools/call，吊销后 401
        HttpResponse<String> tokenResp = send("POST", "/api/v1/admin/knowledge-api-tokens",
                Map.of("name", "v2-mcp", "kbKeys", List.of(KB_KEY)), admin);
        assertThat(tokenResp.statusCode()).as(tokenResp.body()).isEqualTo(200);
        JsonNode tokenNode = JSON.readTree(tokenResp.body());
        String token = tokenNode.path("token").asText();
        long tokenId = tokenNode.path("id").asLong();
        assertThat(token).startsWith("pkb_");
        assertThat(send("GET", "/api/v1/admin/knowledge-api-tokens", null, admin).body())
                .contains("v2-mcp").doesNotContain(token);

        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 1, "method", "initialize",
                "params", Map.of("protocolVersion", "2025-03-26"))).body()).contains("plugento-knowledge");
        HttpResponse<String> noAuth = http.send(HttpRequest.newBuilder(uri("/api/v1/mcp"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(noAuth.statusCode()).isEqualTo(401);
        HttpResponse<String> toolCall = mcp(token, Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call",
                "params", Map.of("name", "knowledge_search", "arguments", Map.of("query", "A002 金额差异"))));
        assertThat(toolCall.statusCode()).isEqualTo(200);
        assertThat(toolCall.body()).contains("采购制度.md").contains("chunkId");
        assertThat(send("DELETE", "/api/v1/admin/knowledge-api-tokens/" + tokenId, null, admin).statusCode())
                .isEqualTo(204);
        assertThat(mcp(token, Map.of("jsonrpc", "2.0", "id", 3, "method", "ping")).statusCode()).isEqualTo(401);

        // 10. 文档源同步记录与定时周期
        HttpResponse<String> source = send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/sources",
                Map.of("name", "周期源", "connectorType", "http-json",
                        "config", "{\"url\":\"http://127.0.0.1:9/none\"}", "syncIntervalMinutes", 60), admin);
        assertThat(source.statusCode()).as(source.body()).isEqualTo(200);
        assertThat(JSON.readTree(source.body()).path("syncIntervalMinutes").asInt()).isEqualTo(60);
        long sourceId = JSON.readTree(source.body()).path("id").asLong();
        send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/sources/" + sourceId + "/sync", Map.of(), admin);
        HttpResponse<String> sourceRuns = send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/sources/" + sourceId + "/runs", null, admin);
        assertThat(sourceRuns.body()).contains("MANUAL").contains("ERROR");
    }

    private HttpResponse<String> mcp(String token, Map<String, Object> body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri("/api/v1/mcp"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private void awaitReady(String admin, String kbKey, long docId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            String body = send("GET", "/api/v1/admin/knowledge-bases/" + kbKey + "/documents?page=1&size=50",
                    null, admin).body();
            for (JsonNode doc : JSON.readTree(body).path("items")) {
                if (doc.path("id").asLong() == docId) {
                    String status = doc.path("status").asText();
                    if ("READY".equals(status) || "READY_LEXICAL".equals(status)) {
                        return;
                    }
                    if ("FAILED".equals(status)) {
                        throw new AssertionError("文档索引失败：" + doc);
                    }
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待文档索引超时：" + docId);
    }

    private HttpResponse<String> upload(String token, String kbKey, String fileName, byte[] bytes) throws Exception {
        String boundary = "----knowledge-v2-" + System.nanoTime();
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

    private String login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private String loginOrNull(String username, String password) {
        try {
            return login(username, password);
        } catch (Exception e) {
            return null;
        }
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
