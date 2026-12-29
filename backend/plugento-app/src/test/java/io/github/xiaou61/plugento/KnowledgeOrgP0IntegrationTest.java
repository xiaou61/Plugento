package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 知识组织层 P0：上下文索引文本、标签过滤、摘要/目录、分块编辑修订回滚、令牌工具范围与限流、MCP 新工具。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.knowledge.dir=${java.io.tmpdir}/plugento-test/knowledge-org-p0"
})
@ActiveProfiles("test")
class KnowledgeOrgP0IntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KB_KEY = "knowledge-org-p0-test";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @AfterEach
    void cleanup() {
        try {
            String admin = loginOrNull("admin", "plugento-dev");
            if (admin != null) {
                send("DELETE", "/api/v1/admin/knowledge-bases/" + KB_KEY, null, admin);
                send("PUT", "/api/v1/admin/settings",
                        Map.of("values", Map.of("features.knowledge", false)), admin);
            }
            jdbcTemplate.update("DELETE FROM knowledge_api_tokens WHERE name LIKE 'p0-%'");
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key LIKE 'knowledge.%' "
                    + "OR setting_key = 'features.knowledge'");
        } catch (Exception ignored) {
            // cleanup best effort
        }
    }

    @Test
    @DisplayName("知识组织层 P0：上下文检索、标签、摘要目录、分块编辑/回滚、MCP 工具范围与限流")
    void knowledgeOrgP0Flow() throws Exception {
        String admin = login("admin", "plugento-dev");
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.knowledge", true)), admin).statusCode()).isEqualTo(200);
        send("DELETE", "/api/v1/admin/knowledge-bases/" + KB_KEY, null, admin);
        HttpResponse<String> kb = send("POST", "/api/v1/admin/knowledge-bases",
                Map.of("key", KB_KEY, "name", "知识组织 P0 测试"), admin);
        assertThat(kb.statusCode()).as(kb.body()).isEqualTo(200);

        // 1. 上传：正文不含文档标题词，索引文本带文档名/章节路径
        byte[] markdown = ("# 费用总则\n\n员工出差需在 3 个工作日内提交报销单，发票金额超过 500 元需附行程单。\n\n"
                + "## 住宿标准\n\n一线城市住宿标准为每晚 600 元，需部门负责人审批。\n\n"
                + "## 交通标准\n\n高铁二等座实报实销，飞机经济舱需提前 7 天预订。\n")
                .getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> uploaded = upload(admin, "星云规范.md", markdown);
        assertThat(uploaded.statusCode()).as(uploaded.body()).isEqualTo(200);
        long docId = JSON.readTree(uploaded.body()).get("id").asLong();
        awaitReady(admin, docId);

        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM knowledge_chunks WHERE document_id = ? AND index_text LIKE '星云规范.md%'",
                Long.class, docId)).isPositive();

        // 2. 文档摘要与章节目录
        JsonNode docs = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents?page=1&size=50", null, admin).body());
        JsonNode docNode = null;
        for (JsonNode item : docs.path("items")) {
            if (item.path("id").asLong() == docId) {
                docNode = item;
            }
        }
        assertThat(docNode).isNotNull();
        assertThat(docNode.path("summary").asText()).contains("员工出差需在 3 个工作日内提交报销单");
        List<String> headings = new ArrayList<>();
        for (JsonNode toc : docNode.path("toc")) {
            headings.add(toc.path("headingPath").asText());
            assertThat(toc.path("anchor").asText()).isNotBlank();
        }
        assertThat(headings).anyMatch(h -> h.contains("住宿标准"));

        // 3. 上下文索引文本：仅靠标题词也能召回
        JsonNode titleHits = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "星云规范", "topK", 5), admin).body());
        assertThat(titleHits.size()).isPositive();
        assertThat(titleHits.get(0).path("documentId").asLong()).isEqualTo(docId);

        // 4. 标签过滤：search 与 debug 均生效
        HttpResponse<String> tagged = send("PATCH",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents/" + docId,
                Map.of("tags", List.of("财务", "2026")), admin);
        assertThat(tagged.statusCode()).as(tagged.body()).isEqualTo(200);
        assertThat(tagged.body()).contains("财务").contains("2026");

        JsonNode hitWithTag = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "星云规范", "topK", 5, "tags", List.of("财务", "2026")), admin).body());
        assertThat(hitWithTag.size()).isPositive();
        JsonNode missWithTag = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "星云规范", "topK", 5, "tags", List.of("不存在")), admin).body());
        assertThat(missWithTag.size()).isZero();
        JsonNode debugWithTag = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "星云规范", "topK", 5, "tags", List.of("财务"), "debug", true), admin).body());
        assertThat(debugWithTag.path("candidates").size()).isPositive();
        JsonNode debugMissTag = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "星云规范", "topK", 5, "tags", List.of("不存在"), "debug", true), admin).body());
        assertThat(debugMissTag.path("candidateCount").asInt()).isZero();

        // 5. 分块编辑、修订列表与回滚
        JsonNode chunks = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents/" + docId + "/chunks", null, admin).body());
        JsonNode target = null;
        for (JsonNode chunk : chunks) {
            if (chunk.path("text").asText().contains("一线城市")) {
                target = chunk;
            }
        }
        assertThat(target).isNotNull();
        long chunkId = target.path("id").asLong();
        String originalText = target.path("text").asText();
        String originalHash = jdbcTemplate.queryForObject(
                "SELECT content_hash FROM knowledge_chunks WHERE id = ?", String.class, chunkId);

        String edited = "一线城市住宿标准调整为每晚六百五十元，需分管领导审批。";
        HttpResponse<String> patch = send("PATCH",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId, Map.of("text", edited), admin);
        assertThat(patch.statusCode()).as(patch.body()).isEqualTo(200);
        assertThat(JSON.readTree(patch.body()).path("text").asText()).isEqualTo(edited);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT content_hash FROM knowledge_chunks WHERE id = ?", String.class, chunkId))
                .isNotEqualTo(originalHash);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT index_text FROM knowledge_chunks WHERE id = ?", String.class, chunkId))
                .startsWith("星云规范.md").contains("六百五十元");

        JsonNode editedHits = JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "六百五十元", "topK", 5), admin).body());
        assertThat(editedHits.size()).isPositive();

        JsonNode revisions = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId + "/revisions", null, admin).body());
        assertThat(revisions.size()).isEqualTo(1);
        assertThat(revisions.get(0).path("revisionNo").asInt()).isEqualTo(1);
        assertThat(revisions.get(0).path("text").asText()).isEqualTo(originalText);

        String secondEdit = "二线城市住宿标准为每晚四百五十元。";
        assertThat(send("PATCH", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId,
                Map.of("text", secondEdit), admin).statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId + "/revisions", null, admin).body())
                .size()).isEqualTo(2);

        HttpResponse<String> rollback = send("POST",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId + "/revisions/1/rollback",
                null, admin);
        assertThat(rollback.statusCode()).as(rollback.body()).isEqualTo(200);
        assertThat(JSON.readTree(rollback.body()).path("text").asText()).isEqualTo(originalText);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT index_text FROM knowledge_chunks WHERE id = ?", String.class, chunkId))
                .doesNotContain("六百五十元").doesNotContain("四百五十元");
        assertThat(JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/chunks/" + chunkId + "/revisions", null, admin).body())
                .size()).isEqualTo(3);
        assertThat(JSON.readTree(send("POST", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/search",
                Map.of("query", "六百五十元", "topK", 5), admin).body()).size()).isZero();

        // 6. 访问令牌：工具范围 + 限流
        HttpResponse<String> scopeTokenResp = send("POST", "/api/v1/admin/knowledge-api-tokens",
                Map.of("name", "p0-scope", "kbKeys", List.of(KB_KEY),
                        "tools", List.of("list_knowledge_bases", "read_document")), admin);
        assertThat(scopeTokenResp.statusCode()).as(scopeTokenResp.body()).isEqualTo(200);
        String scopeToken = JSON.readTree(scopeTokenResp.body()).path("token").asText();
        assertThat(send("GET", "/api/v1/admin/knowledge-api-tokens", null, admin).body())
                .contains("p0-scope").contains("list_knowledge_bases").contains("\"rateLimitPerMinute\":0");

        JsonNode scopeTools = JSON.readTree(mcp(scopeToken, Map.of("jsonrpc", "2.0", "id", 1,
                "method", "tools/list")).body()).path("result").path("tools");
        List<String> scopeNames = new ArrayList<>();
        for (JsonNode tool : scopeTools) {
            scopeNames.add(tool.path("name").asText());
        }
        assertThat(scopeNames).containsExactlyInAnyOrder("list_knowledge_bases", "read_document");

        HttpResponse<String> denied = mcp(scopeToken, Map.of("jsonrpc", "2.0", "id", 2, "method", "tools/call",
                "params", Map.of("name", "knowledge_search", "arguments", Map.of("query", "星云规范"))));
        assertThat(denied.statusCode()).isEqualTo(200);
        assertThat(denied.body()).contains("令牌未授权该工具").contains("\"isError\":true");

        HttpResponse<String> listBases = mcp(scopeToken, Map.of("jsonrpc", "2.0", "id", 3, "method", "tools/call",
                "params", Map.of("name", "list_knowledge_bases", "arguments", Map.of())));
        assertThat(listBases.statusCode()).isEqualTo(200);
        assertThat(listBases.body()).contains(KB_KEY).contains("知识组织 P0 测试");

        HttpResponse<String> readDoc = mcp(scopeToken, Map.of("jsonrpc", "2.0", "id", 4, "method", "tools/call",
                "params", Map.of("name", "read_document", "arguments", Map.of("documentId", docId))));
        assertThat(readDoc.statusCode()).isEqualTo(200);
        assertThat(readDoc.body()).contains("摘要：").contains("住宿标准").contains("交通标准");

        HttpResponse<String> readSection = mcp(scopeToken, Map.of("jsonrpc", "2.0", "id", 5, "method", "tools/call",
                "params", Map.of("name", "read_document",
                        "arguments", Map.of("documentId", docId, "section", "住宿"))));
        assertThat(readSection.statusCode()).isEqualTo(200);
        assertThat(readSection.body()).contains("一线城市住宿标准").doesNotContain("高铁二等座");

        // 限流令牌：每分钟 1 次 tools/call
        HttpResponse<String> rateTokenResp = send("POST", "/api/v1/admin/knowledge-api-tokens",
                Map.of("name", "p0-rate", "kbKeys", List.of(KB_KEY), "rateLimitPerMinute", 1), admin);
        assertThat(rateTokenResp.statusCode()).as(rateTokenResp.body()).isEqualTo(200);
        String rateToken = JSON.readTree(rateTokenResp.body()).path("token").asText();
        assertThat(send("GET", "/api/v1/admin/knowledge-api-tokens", null, admin).body())
                .contains("p0-rate").contains("\"rateLimitPerMinute\":1");
        Map<String, Object> searchCall = Map.of("jsonrpc", "2.0", "id", 6, "method", "tools/call",
                "params", Map.of("name", "knowledge_search", "arguments", Map.of("query", "星云规范")));
        assertThat(mcp(rateToken, searchCall).statusCode()).isEqualTo(200);
        HttpResponse<String> limited = mcp(rateToken, searchCall);
        assertThat(limited.statusCode()).isEqualTo(429);
        assertThat(limited.body()).contains("请求过于频繁");

        // 全量工具令牌：knowledge_search 支持 tags 过滤
        HttpResponse<String> allTokenResp = send("POST", "/api/v1/admin/knowledge-api-tokens",
                Map.of("name", "p0-all", "kbKeys", List.of(KB_KEY)), admin);
        assertThat(allTokenResp.statusCode()).as(allTokenResp.body()).isEqualTo(200);
        String allToken = JSON.readTree(allTokenResp.body()).path("token").asText();
        assertThat(JSON.readTree(mcp(allToken, Map.of("jsonrpc", "2.0", "id", 7, "method", "tools/list")).body())
                .path("result").path("tools").size()).isEqualTo(4);
        HttpResponse<String> taggedSearch = mcp(allToken, Map.of("jsonrpc", "2.0", "id", 8, "method", "tools/call",
                "params", Map.of("name", "knowledge_search",
                        "arguments", Map.of("query", "星云规范", "tags", List.of("财务")))));
        assertThat(taggedSearch.statusCode()).isEqualTo(200);
        assertThat(taggedSearch.body()).contains("星云规范.md");
        HttpResponse<String> tagMissSearch = mcp(allToken, Map.of("jsonrpc", "2.0", "id", 9, "method", "tools/call",
                "params", Map.of("name", "knowledge_search",
                        "arguments", Map.of("query", "星云规范", "tags", List.of("不存在")))));
        assertThat(tagMissSearch.statusCode()).isEqualTo(200);
        assertThat(tagMissSearch.body()).contains("未在企业知识库中检索到相关内容");
    }

    private HttpResponse<String> mcp(String token, Map<String, Object> body) throws Exception {
        return http.send(HttpRequest.newBuilder(uri("/api/v1/mcp"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    private void awaitReady(String admin, long docId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            String body = send("GET", "/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents?page=1&size=50",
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

    private HttpResponse<String> upload(String token, String fileName, byte[] bytes) throws Exception {
        String boundary = "----knowledge-org-p0-" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: text/markdown\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/admin/knowledge-bases/" + KB_KEY + "/documents"))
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
}
