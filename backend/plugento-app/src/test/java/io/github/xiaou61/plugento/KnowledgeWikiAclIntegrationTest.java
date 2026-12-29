package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.acl.AclApi;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.knowledge.tools.KnowledgeToolProvider;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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

/** 知识库 Wiki 知识编译（编译/互链/编辑/修订/回滚）与文档级 ACL 检索过滤（ADR-0065）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.knowledge.dir=${java.io.tmpdir}/plugento-test/knowledge-wiki-acl"
})
@ActiveProfiles("test")
class KnowledgeWikiAclIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KB_KEY = "knowledge-wiki-acl-test";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    KnowledgeToolProvider knowledgeToolProvider;

    @Autowired
    AclApi aclApi;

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
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key LIKE 'knowledge.%' "
                    + "OR setting_key = 'features.knowledge'");
        } catch (Exception ignored) {
            // cleanup best effort
        }
    }

    @Test
    @DisplayName("Wiki 编译/互链/编辑/修订/回滚 + 文档级 ACL 过滤检索结果")
    void wikiAndDocumentAclFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.knowledge", true)), admin).statusCode()).isEqualTo(200);
        send("DELETE", "/api/v1/admin/knowledge-bases/" + KB_KEY, null, admin);
        HttpResponse<String> kb = send("POST", "/api/v1/admin/knowledge-bases",
                Map.of("key", KB_KEY, "name", "Wiki 测试知识库", "description", "采购与差旅制度"), admin);
        assertThat(kb.statusCode()).as(kb.body()).isEqualTo(200);

        byte[] purchase = ("# 采购流程\n\nA002 金额差异超过 50 元需采购确认，批次号必须一致。\n\n"
                + "## 供应商补单\n\nA006 缺失需供应商补开票据，批次 B-2026 需复核。\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] travel = ("# 差旅报销\n\n员工出差需在 3 个工作日内提交报销单。\n\n"
                + "## 住宿标准\n\n一线城市住宿标准为每晚 600 元。\n")
                .getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> uploadA = upload(admin, "采购制度.md", purchase);
        HttpResponse<String> uploadB = upload(admin, "差旅制度.md", travel);
        assertThat(uploadA.statusCode()).as(uploadA.body()).isEqualTo(200);
        assertThat(uploadB.statusCode()).as(uploadB.body()).isEqualTo(200);
        long docA = JSON.readTree(uploadA.body()).get("id").asLong();
        long docB = JSON.readTree(uploadB.body()).get("id").asLong();
        awaitReady(admin, docA);
        awaitReady(admin, docB);

        // 1. 编译：index + 每篇 READY 文档一页，带来源锚点与互链
        HttpResponse<String> compile = send("POST",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/compile", null, admin);
        assertThat(compile.statusCode()).as(compile.body()).isEqualTo(200);
        JsonNode compileNode = JSON.readTree(compile.body());
        assertThat(compileNode.path("created").asInt()).isEqualTo(3);
        assertThat(compileNode.path("total").asInt()).isEqualTo(3);

        JsonNode pages = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages", null, admin).body());
        assertThat(pages.size()).isEqualTo(3);
        String docSlug = "doc-" + docA;
        HttpResponse<String> pageResp = send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug, null, admin);
        assertThat(pageResp.statusCode()).as(pageResp.body()).isEqualTo(200);
        JsonNode page = JSON.readTree(pageResp.body());
        assertThat(page.path("title").asText()).isEqualTo("采购制度.md");
        assertThat(page.path("versionNo").asInt()).isEqualTo(1);
        String compiledContent = page.path("contentMd").asText();
        assertThat(compiledContent).contains("# 采购制度.md").contains("采购流程")
                .contains("来源：采购制度.md#").contains("相关文档").contains("](doc-" + docB + ")");
        assertThat(page.path("sourceRefs").size()).isPositive();
        assertThat(page.path("sourceRefs").get(0).path("documentId").asLong()).isEqualTo(docA);
        assertThat(page.path("sourceRefs").get(0).path("anchor").asText()).isNotBlank();

        JsonNode indexPage = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/index", null, admin).body());
        assertThat(indexPage.path("contentMd").asText())
                .contains("[采购制度.md](doc-" + docA + ")").contains("[差旅制度.md](doc-" + docB + ")");

        // 2. 编辑：快照旧版本为修订 1，版本号递增
        HttpResponse<String> edit1 = send("PATCH",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug,
                Map.of("title", "采购制度（人工修订）",
                        "contentMd", "# 采购制度（人工修订）\n\n人工修订内容\n\n来源：采购制度.md#采购流程"),
                admin);
        assertThat(edit1.statusCode()).as(edit1.body()).isEqualTo(200);
        assertThat(JSON.readTree(edit1.body()).path("versionNo").asInt()).isEqualTo(2);
        assertThat(JSON.readTree(edit1.body()).path("title").asText()).isEqualTo("采购制度（人工修订）");

        JsonNode revisions = JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug + "/revisions",
                null, admin).body());
        assertThat(revisions.size()).isEqualTo(1);
        assertThat(revisions.get(0).path("versionNo").asInt()).isEqualTo(1);
        assertThat(revisions.get(0).path("title").asText()).isEqualTo("采购制度.md");
        assertThat(revisions.get(0).path("contentMd").asText()).contains("A002");

        HttpResponse<String> edit2 = send("PATCH",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug,
                Map.of("title", "采购制度 v3", "contentMd", "# 采购制度 v3\n\n第二版人工内容"), admin);
        assertThat(edit2.statusCode()).as(edit2.body()).isEqualTo(200);
        assertThat(JSON.readTree(edit2.body()).path("versionNo").asInt()).isEqualTo(3);
        assertThat(JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug + "/revisions",
                null, admin).body()).size()).isEqualTo(2);

        // 3. 回滚到修订 1：先快照当前 v3，再恢复原文，版本号递增到 4
        HttpResponse<String> rollback = send("POST",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug
                        + "/revisions/1/rollback", null, admin);
        assertThat(rollback.statusCode()).as(rollback.body()).isEqualTo(200);
        JsonNode rolled = JSON.readTree(rollback.body());
        assertThat(rolled.path("title").asText()).isEqualTo("采购制度.md");
        assertThat(rolled.path("contentMd").asText()).isEqualTo(compiledContent);
        assertThat(rolled.path("versionNo").asInt()).isEqualTo(4);
        assertThat(JSON.readTree(send("GET",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/pages/" + docSlug + "/revisions",
                null, admin).body()).size()).isEqualTo(3);

        // 4. 内容与编译结果一致时重新编译全部跳过
        HttpResponse<String> recompile = send("POST",
                "/api/v1/admin/knowledge-bases/" + KB_KEY + "/wiki/compile", null, admin);
        assertThat(recompile.statusCode()).as(recompile.body()).isEqualTo(200);
        JsonNode recompileNode = JSON.readTree(recompile.body());
        assertThat(recompileNode.path("created").asInt()).isZero();
        assertThat(recompileNode.path("updated").asInt()).isZero();
        assertThat(recompileNode.path("skipped").asInt()).isEqualTo(3);

        // 5. 文档级 ACL：无条目默认放行；有条目后未命中用户检索不到该文档
        long outsider = 9_876_543L;
        assertThat(searchAs("A002 金额差异", outsider)).contains("采购制度.md");
        var entry = aclApi.grant(1L, 1L, "knowledge_document", docA, "USER", "1", "USE", "ALLOW");
        try {
            assertThat(searchAs("A002 金额差异", outsider)).doesNotContain("采购制度.md");
            assertThat(searchAs("A002 金额差异", 1L)).contains("采购制度.md");
            // 未设 ACL 的文档不受影响
            assertThat(searchAs("一线城市住宿标准", outsider)).contains("差旅制度.md");
        } finally {
            aclApi.revoke(1L, "knowledge_document", docA, entry.id());
        }
        assertThat(searchAs("A002 金额差异", outsider)).contains("采购制度.md");
    }

    private String searchAs(String query, long userId) {
        ToolInvocationContext context = new ToolInvocationContext(1L, 0L, 900_010L, "call-wiki-acl", userId,
                null, null);
        return knowledgeToolProvider.invoke("knowledge_search",
                JSON.writeValueAsString(Map.of("query", query, "topK", 5)), context).content();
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
        String boundary = "----knowledge-wiki-acl-" + System.nanoTime();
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
