package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.cluster.ClusterLock;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.HtmlWidgetToolProvider;
import io.github.xiaou61.plugento.knowledge.parse.DocumentParser;
import io.github.xiaou61.plugento.knowledge.parse.TextChunker;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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

/** rc.3 扩项集成测试：站内通知、消息撤回/编辑、免登录分享链接、跨工作区协作、通用 ACL、HTML 产物、知识库 Phase 3。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class Rc3ExtrasIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    HtmlWidgetToolProvider htmlWidgetToolProvider;

    @Autowired
    ClusterLock clusterLock;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void registerStubModel() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "extras-test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
            }
        });
    }

    @AfterEach
    void resetSettings() {
        jdbcTemplate.update(
                "DELETE FROM workspace_settings WHERE setting_key IN ('knowledge.queryRewrite','knowledge.rerank')");
    }

    @Test
    @DisplayName("站内通知、聊天消息编辑/撤回与广播更新")
    void notificationsAndChatEditRecall() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member m1 = createMember(admin, "通知甲");
        Member m2 = createMember(admin, "通知乙");
        Member m3 = createMember(admin, "通知丙");
        long agentId = createAgent(admin, "通知测试 Agent");
        long sessionId = createSession(admin, agentId);
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);

            // @成员 提及写入站内通知
            long chatEventId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "@" + m2.displayName + " 请看下这个数",
                            "mentions", List.of(Map.of("type", "user", "id", m2.id, "label", m2.displayName))),
                    m1.token).body()).path("id").asLong();
            JsonNode m2Notifications = JSON.readTree(get("/api/v1/notifications?page=1&size=10", m2.token).body());
            assertThat(m2Notifications.path("total").asLong()).isGreaterThanOrEqualTo(1);
            JsonNode mention = m2Notifications.path("items").get(0);
            assertThat(mention.path("type").asText()).isEqualTo("mention");
            assertThat(mention.path("title").asText()).contains(m1.displayName);
            assertThat(mention.path("sessionId").asLong()).isEqualTo(sessionId);
            assertThat(JSON.readTree(get("/api/v1/notifications/unread-count", m2.token).body()).path("count").asLong())
                    .isGreaterThanOrEqualTo(1);
            assertThat(postJson("/api/v1/notifications/" + mention.path("id").asLong() + "/read", Map.of(), m2.token)
                    .statusCode()).isEqualTo(204);
            assertThat(postJson("/api/v1/notifications/read-all", Map.of(), m2.token).statusCode()).isEqualTo(204);
            assertThat(JSON.readTree(get("/api/v1/notifications/unread-count", m2.token).body()).path("count").asLong())
                    .isZero();
            // 别人的通知不可标记已读
            assertThat(postJson("/api/v1/notifications/" + mention.path("id").asLong() + "/read", Map.of(), m1.token)
                    .statusCode()).isEqualTo(404);

            // BUG-01 回归：@ 非会话成员 / 不存在的用户 id 不产生通知（非成员访问会话仍 404）
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "@" + m3.displayName + " 越权通知",
                            "mentions", List.of(Map.of("type", "user", "id", m3.id, "label", m3.displayName),
                                    Map.of("type", "user", "id", 987654321, "label", "ghost"))),
                    m1.token).statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(get("/api/v1/notifications?page=1&size=10", m3.token).body())
                    .path("total").asLong()).isZero();
            assertThat(get("/api/v1/sessions/" + sessionId, m3.token).statusCode()).isEqualTo(404);

            // 分享给新成员：被分享人收到 session.shared 通知
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m3.id, "role", "VIEWER"), admin).statusCode()).isEqualTo(200);
            JsonNode m3Notes = JSON.readTree(get("/api/v1/notifications?page=1&size=10", m3.token).body());
            assertThat(m3Notes.path("items").get(0).path("type").asText()).isEqualTo("session.shared");

            // 编辑：仅发送人可编辑；更新后 payload 带 editedAt
            HttpResponse<String> edited = sendJson(
                    "/api/v1/sessions/" + sessionId + "/chat-messages/" + chatEventId,
                    Map.of("content", "改过的内容"), m1.token, "PATCH");
            assertThat(edited.statusCode()).as(edited.body()).isEqualTo(200);
            JsonNode editedPayload = JSON.readTree(JSON.readTree(edited.body()).path("payload").asText());
            assertThat(editedPayload.path("content").asText()).isEqualTo("改过的内容");
            assertThat(editedPayload.has("editedAt")).isTrue();
            assertThat(sendJson("/api/v1/sessions/" + sessionId + "/chat-messages/" + chatEventId,
                    Map.of("content", "别人改"), m2.token, "PATCH").statusCode()).isEqualTo(403);

            // 撤回：非发送人（Participant）403；发送人本人可撤回；Editor/Owner 可撤回他人消息
            long m2ChatId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "乙的聊天"), m2.token).body()).path("id").asLong();
            assertThat(delete("/api/v1/sessions/" + sessionId + "/chat-messages/" + m2ChatId, m1.token).statusCode())
                    .isEqualTo(403);
            HttpResponse<String> recalled = delete("/api/v1/sessions/" + sessionId + "/chat-messages/" + m2ChatId,
                    m2.token);
            assertThat(recalled.statusCode()).as(recalled.body()).isEqualTo(200);
            JsonNode recalledPayload = JSON.readTree(JSON.readTree(recalled.body()).path("payload").asText());
            assertThat(recalledPayload.path("recalled").asBoolean()).isTrue();
            assertThat(recalledPayload.path("content").asText()).isEqualTo("已撤回消息");
            // 已撤回消息不可再编辑
            assertThat(sendJson("/api/v1/sessions/" + sessionId + "/chat-messages/" + m2ChatId,
                    Map.of("content", "再改"), m2.token, "PATCH").statusCode()).isEqualTo(400);
            // Owner 可撤回他人消息
            assertThat(delete("/api/v1/sessions/" + sessionId + "/chat-messages/" + chatEventId, admin).statusCode())
                    .isEqualTo(200);
            JsonNode detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, admin).body());
            JsonNode lastEvent = detail.path("events").get(detail.path("events").size() - 1);
            JsonNode lastPayload = JSON.readTree(lastEvent.path("payload").asText());
            assertThat(lastPayload.path("recalled").asBoolean()).isTrue();
            assertThat(lastPayload.path("content").asText()).isEqualTo("已撤回消息");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
            deleteMember(admin, m3.id);
        }
    }

    @Test
    @DisplayName("免登录分享链接：创建/公开读取/撤销，且不暴露内部字段")
    void publicShareLinks() throws Exception {
        String admin = login("admin", "plugento-dev");
        long agentId = createAgent(admin, "分享链接 Agent");
        long sessionId = createSession(admin, agentId);
        try {
            postJson("/api/v1/sessions/" + sessionId + "/chat-messages", Map.of("content", "公开分享的聊天"), admin);
            HttpResponse<String> created = postJson("/api/v1/sessions/" + sessionId + "/share-links",
                    Map.of("expiresInHours", 24), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            JsonNode link = JSON.readTree(created.body());
            String token = link.path("token").asText();
            assertThat(token).isNotBlank();
            assertThat(link.path("path").asText()).isEqualTo("/share/" + token);
            long linkId = link.path("link").path("id").asLong();
            assertThat(link.path("link").path("tokenPrefix").asText()).isNotEmpty();

            // 免登录读取
            HttpResponse<String> publicView = get("/api/v1/public/shares/" + token, null);
            assertThat(publicView.statusCode()).as(publicView.body()).isEqualTo(200);
            JsonNode view = JSON.readTree(publicView.body());
            assertThat(view.path("title").asText()).isNotBlank();
            assertThat(view.path("events").toString()).contains("公开分享的聊天");
            assertThat(view.toString()).doesNotContain("userId").doesNotContain("members");
            // 无效 token 404
            assertThat(get("/api/v1/public/shares/not-a-real-token", null).statusCode()).isEqualTo(404);
            // 列表只回前缀，不回明文 token
            String listed = get("/api/v1/sessions/" + sessionId + "/share-links", admin).body();
            assertThat(listed).contains(link.path("link").path("tokenPrefix").asText()).doesNotContain(token);
            // 非 Owner 不能创建
            Member m1 = createMember(admin, "分享链接成员");
            try {
                postJson("/api/v1/sessions/" + sessionId + "/members", Map.of("userId", m1.id, "role", "EDITOR"),
                        admin);
                assertThat(postJson("/api/v1/sessions/" + sessionId + "/share-links", Map.of(), m1.token)
                        .statusCode()).isEqualTo(403);
                assertThat(delete("/api/v1/sessions/" + sessionId + "/share-links/" + linkId, m1.token)
                        .statusCode()).isEqualTo(403);
            } finally {
                deleteMember(admin, m1.id);
            }
            // 撤销后 404
            assertThat(delete("/api/v1/sessions/" + sessionId + "/share-links/" + linkId, admin).statusCode())
                    .isEqualTo(204);
            assertThat(get("/api/v1/public/shares/" + token, null).statusCode()).isEqualTo(404);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("跨工作区协作与通用 ACL：他工作区用户被分享后可协作，Agent ACL 拒绝/允许生效")
    void crossWorkspaceAndAcl() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member m1 = createMember(admin, "跨区甲");
        Member m2 = createMember(admin, "跨区乙");
        long agentId = createAgent(admin, "跨区 Agent");
        long sessionId = createSession(admin, agentId);
        long otherWorkspaceId = -1;
        try {
            // 准备第二个工作区并把 m2 的成员关系移到该工作区
            jdbcTemplate.update("INSERT INTO workspaces (name, created_at, updated_at) VALUES (?, NOW(3), NOW(3))",
                    "跨区测试工作区");
            otherWorkspaceId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM workspaces", Long.class);
            jdbcTemplate.update("UPDATE memberships SET workspace_id = ? WHERE user_id = ?", otherWorkspaceId, m2.id);
            // 该用户在当前工作区不再是成员，但 session_members 写入允许跨工作区 ACTIVE 用户
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(get("/api/v1/auth/me", m2.token).body()).path("workspaceId").asLong())
                    .isEqualTo(otherWorkspaceId);
            // m2 的会话列表包含跨工作区共享会话
            String m2List = get("/api/v1/sessions?page=1&size=100", m2.token).body();
            assertThat(m2List).contains("\"id\":" + sessionId);
            // m2 可读会话、发聊天、发起 Run（Run 在会话所属工作区执行）
            assertThat(get("/api/v1/sessions/" + sessionId, m2.token).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages", Map.of("content", "来自另一个工作区"),
                    m2.token).statusCode()).isEqualTo(200);
            HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "跨区提问"), m2.token);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).path("id").asLong();
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
            assertThat(jdbcTemplate.queryForObject("SELECT initiator_user_id FROM runs WHERE id = ?", Long.class, runId))
                    .isEqualTo(m2.id);
            // 成员目录 scope=all 可跨工作区搜索
            String directory = get("/api/v1/member-directory?scope=all&q=" + encode(m2.displayName), admin).body();
            assertThat(directory).contains(String.valueOf(m2.id));

            // 跨工作区文件下载：会话绑定文件仅成员可下载；未绑定上传件不可跨区访问
            long uploadFileId = uploadFile(admin, "cross.txt", "跨区文件内容");
            long attachRunId = startRunWithFile(admin, sessionId, uploadFileId);
            assertThat(awaitRun(admin, attachRunId)).isEqualTo("COMPLETED");
            assertThat(getBytes("/api/v1/files/" + uploadFileId + "/content", m2.token).statusCode()).isEqualTo(200);
            long looseFile = uploadFile(admin, "loose.txt", "未绑定");
            assertThat(getBytes("/api/v1/files/" + looseFile + "/content", m2.token).statusCode()).isEqualTo(404);

            // 通用 ACL：默认允许 → 拒绝 ROLE MEMBER 后 m1 看不到/不能用该 Agent，ADMIN 不受影响
            assertThat(get("/api/v1/agents", m1.token).body()).contains("\"id\":" + agentId);
            HttpResponse<String> deny = postJson("/api/v1/acl/agent/" + agentId,
                    Map.of("subjectType", "ROLE", "subjectId", "MEMBER", "permission", "USE", "effect", "DENY"), admin);
            assertThat(deny.statusCode()).as(deny.body()).isEqualTo(200);
            long denyEntryId = JSON.readTree(deny.body()).path("id").asLong();
            assertThat(get("/api/v1/agents", m1.token).body()).doesNotContain("\"id\":" + agentId);
            assertThat(postJson("/api/v1/sessions", Map.of("title", "ACL 会话", "agentProfileId", agentId), m1.token)
                    .statusCode()).isEqualTo(403);
            assertThat(get("/api/v1/agents", admin).body()).contains("\"id\":" + agentId);
            // 非管理员不能访问 ACL 管理接口
            assertThat(get("/api/v1/acl/agent/" + agentId, m1.token).statusCode()).isEqualTo(403);
            assertThat(get("/api/v1/acl/agent/" + agentId, admin).body()).contains("\"subjectId\":\"MEMBER\"");
            // 删除 DENY 后恢复默认允许
            assertThat(delete("/api/v1/acl/agent/" + agentId + "/" + denyEntryId, admin).statusCode()).isEqualTo(204);
            assertThat(get("/api/v1/agents", m1.token).body()).contains("\"id\":" + agentId);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            if (otherWorkspaceId > 0) {
                jdbcTemplate.update("UPDATE memberships SET workspace_id = 1 WHERE user_id = ?", m2.id);
                jdbcTemplate.update("DELETE FROM workspaces WHERE id = ?", otherWorkspaceId);
            }
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
        }
    }

    @Test
    @DisplayName("交互式沙箱 HTML 产物：版本化生成、事件广播、成员鉴权与严格 CSP 渲染")
    void htmlWidgetsVersionedAndSandboxed() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member m1 = createMember(admin, "产物成员");
        long agentId = createAgent(admin, "HTML 产物 Agent");
        long sessionId = createSession(admin, agentId);
        try {
            postJson("/api/v1/sessions/" + sessionId + "/members", Map.of("userId", m1.id, "role", "VIEWER"), admin);
            ToolInvocationContext ctx = new ToolInvocationContext(1L, sessionId, 999999L, "call-1", 1L, null, null);
            var first = htmlWidgetToolProvider.invoke("html_widget",
                    "{\"name\":\"对账看板\",\"html\":\"<html><body><h1>v1</h1></body></html>\"}", ctx);
            assertThat(first.error()).isFalse();
            assertThat(first.content()).contains("对账看板").contains("v1");
            var second = htmlWidgetToolProvider.invoke("html_widget",
                    "{\"name\":\"对账看板\",\"html\":\"<html><body><h1>v2</h1></body></html>\"}", ctx);
            assertThat(second.error()).isFalse();
            assertThat(second.content()).contains("v2");

            JsonNode widgets = JSON.readTree(get("/api/v1/sessions/" + sessionId + "/widgets", m1.token).body());
            assertThat(widgets.size()).isEqualTo(2);
            assertThat(widgets.get(0).path("version").asInt()).isEqualTo(1);
            assertThat(widgets.get(1).path("version").asInt()).isEqualTo(2);
            long widgetId = widgets.get(1).path("id").asLong();

            HttpResponse<byte[]> render = getBytes("/api/v1/widgets/" + widgetId + "/render", m1.token);
            assertThat(render.statusCode()).isEqualTo(200);
            assertThat(new String(render.body(), StandardCharsets.UTF_8)).contains("<h1>v2</h1>");
            assertThat(render.headers().firstValue("Content-Security-Policy").orElse(""))
                    .contains("sandbox").contains("allow-scripts").contains("connect-src 'none'");
            // 非成员 404（HTML_WIDGET 事件也已落库）
            Member outsider = createMember(admin, "产物外人");
            try {
                assertThat(get("/api/v1/sessions/" + sessionId + "/widgets", outsider.token).statusCode()).isEqualTo(404);
                assertThat(getBytes("/api/v1/widgets/" + widgetId + "/render", outsider.token).statusCode())
                        .isEqualTo(404);
            } finally {
                deleteMember(admin, outsider.id);
            }
            assertThat(get("/api/v1/sessions/" + sessionId, admin).body()).contains("HTML_WIDGET");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
        }
    }

    @Test
    @DisplayName("知识库 Phase 3：召回评测、文档源同步、查询改写/重排设置项与表格分块增强")
    void knowledgePhase3() throws Exception {
        String admin = login("admin", "plugento-dev");
        sendJson("/api/v1/admin/settings", Map.of("values", Map.of("features.knowledge", true)), admin, "PUT");
        String kbKey = "phase3-kb-" + System.nanoTime() % 100000;
        HttpResponse<String> createdKb = postJson("/api/v1/admin/knowledge-bases",
                Map.of("key", kbKey, "name", "Phase3 知识库"), admin);
        assertThat(createdKb.statusCode()).as(createdKb.body()).isEqualTo(200);
        HttpServer sourceServer = null;
        try {
            String docName = "对账制度.md";
            long docId = uploadKnowledge(admin, kbKey, docName, "北京对账口径：金额以含税价为准，华东按分贝结算。");
            awaitDocumentReady(admin, kbKey, docId);

            // 召回评测
            HttpResponse<String> eval = postJson("/api/v1/admin/knowledge-bases/" + kbKey + "/evaluate",
                    Map.of("cases", List.of(Map.of("query", "北京对账口径", "expectedDocumentName", docName)),
                            "topK", 5), admin);
            assertThat(eval.statusCode()).as(eval.body()).isEqualTo(200);
            JsonNode result = JSON.readTree(eval.body());
            assertThat(result.path("total").asInt()).isEqualTo(1);
            assertThat(result.path("recall").asDouble()).isEqualTo(1.0);
            assertThat(result.path("cases").get(0).path("recallHit").asBoolean()).isTrue();

            // 文档源同步（http-json）
            sourceServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            sourceServer.createContext("/docs", exchange -> {
                byte[] bytes = ("[{\"title\":\"源文档一\",\"content\":\"来源接口的独有内容 蓝鲸口径\"}]")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            });
            sourceServer.start();
            String sourceUrl = "http://127.0.0.1:" + sourceServer.getAddress().getPort() + "/docs";
            HttpResponse<String> source = postJson("/api/v1/admin/knowledge-bases/" + kbKey + "/sources",
                    Map.of("name", "接口文档源", "config", "{\"url\":\"" + sourceUrl + "\"}"), admin);
            assertThat(source.statusCode()).as(source.body()).isEqualTo(200);
            long sourceId = JSON.readTree(source.body()).path("id").asLong();
            HttpResponse<String> sync = postJson(
                    "/api/v1/admin/knowledge-bases/" + kbKey + "/sources/" + sourceId + "/sync", Map.of(), admin);
            assertThat(sync.statusCode()).as(sync.body()).isEqualTo(200);
            assertThat(JSON.readTree(sync.body()).path("synced").asInt()).isEqualTo(1);
            // BUG-02 回归：重复同步内容未变时幂等，同名文档保持 1 份
            HttpResponse<String> syncAgain = postJson(
                    "/api/v1/admin/knowledge-bases/" + kbKey + "/sources/" + sourceId + "/sync", Map.of(), admin);
            assertThat(syncAgain.statusCode()).as(syncAgain.body()).isEqualTo(200);
            assertThat(JSON.readTree(syncAgain.body()).path("synced").asInt()).isEqualTo(1);
            int sourceDocCount = 0;
            for (JsonNode doc : JSON.readTree(get("/api/v1/admin/knowledge-bases/" + kbKey
                    + "/documents?page=1&size=50", admin).body()).path("items")) {
                if ("源文档一.md".equals(doc.path("name").asText())) {
                    sourceDocCount++;
                }
            }
            assertThat(sourceDocCount).as("重复同步后同名文档数量").isEqualTo(1);
            // 同步得到的文档可被检索
            awaitSearchHit(admin, kbKey, "蓝鲸口径", "源文档一");
            assertThat(get("/api/v1/admin/knowledge-bases/" + kbKey + "/sources", admin).statusCode()).isEqualTo(200);
            assertThat(delete("/api/v1/admin/knowledge-bases/" + kbKey + "/sources/" + sourceId, admin).statusCode())
                    .isEqualTo(204);

            // 新增设置项存在（默认关闭）
            JsonNode settings = JSON.readTree(get("/api/v1/admin/settings", admin).body());
            assertThat(settings.toString()).contains("knowledge.queryRewrite").contains("knowledge.rerank");

            // 表格增强：超长 Markdown 表格分块时每个分块重复表头
            StringBuilder table = new StringBuilder("| 项目 | 金额 |\n| --- | --- |\n");
            for (int i = 0; i < 30; i++) {
                table.append("| 项目").append(i).append(" | ").append(i * 100).append(" 元整 |\n");
            }
            List<TextChunker.Chunk> chunks = TextChunker.chunk(
                    List.of(new DocumentParser.Section("表", table.toString())), 200, 20);
            assertThat(chunks.size()).isGreaterThan(1);
            for (TextChunker.Chunk chunk : chunks) {
                assertThat(chunk.text()).startsWith("| 项目 | 金额 |");
                assertThat(chunk.text()).contains("| --- | --- |");
            }
        } finally {
            if (sourceServer != null) {
                sourceServer.stop(0);
            }
            delete("/api/v1/admin/knowledge-bases/" + kbKey, admin);
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key = 'features.knowledge'");
        }
    }

    @Test
    @DisplayName("单实例默认：ClusterLock 未配置 Redis 时为空操作且可正常关闭")
    void clusterLockDisabledByDefault() {
        assertThat(clusterLock.enabled()).isFalse();
        try (ClusterLock.Lease lease = clusterLock.acquire(123L)) {
            assertThat(lease).isNotNull();
        }
    }

    // ---------- helpers ----------

    private void awaitDocumentReady(String admin, String kbKey, long docId) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            String body = get("/api/v1/admin/knowledge-bases/" + kbKey + "/documents?page=1&size=50", admin).body();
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

    private void awaitSearchHit(String admin, String kbKey, String query, String expectedDocName) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> search = postJson("/api/v1/admin/knowledge-bases/" + kbKey + "/search",
                    Map.of("query", query, "topK", 5), admin);
            if (search.statusCode() == 200 && search.body().contains(expectedDocName)) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("等待检索命中超时：" + query);
    }

    private long uploadKnowledge(String admin, String kbKey, String fileName, String content) throws Exception {
        String boundary = "----plugento-" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: text/markdown\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(content.getBytes(StandardCharsets.UTF_8));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/admin/knowledge-bases/" + kbKey + "/documents"))
                .timeout(Duration.ofSeconds(20))
                .header("Cookie", admin)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("id").asLong();
    }

    private long startRunWithFile(String admin, long sessionId, long fileId) throws Exception {
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", "带附件", "attachmentIds", List.of(fileId)), admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private long uploadFile(String token, String fileName, String content) throws Exception {
        String boundary = "----plugento-" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: text/plain\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(content.getBytes(StandardCharsets.UTF_8));
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/files"))
                .timeout(Duration.ofSeconds(20))
                .header("Cookie", token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("id").asLong();
    }

    private HttpResponse<byte[]> getBytes(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private record Member(long id, String token, String displayName) {}

    private Member createMember(String admin, String prefix) throws Exception {
        String username = "extras_" + System.nanoTime();
        String displayName = prefix + "_" + System.nanoTime() % 100000;
        HttpResponse<String> created = postJson("/api/v1/members", Map.of(
                "username", username, "password", "member-pass-123",
                "displayName", displayName, "role", "MEMBER"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = JSON.readTree(created.body()).path("id").asLong();
        return new Member(id, login(username, "member-pass-123"), displayName);
    }

    private void deleteMember(String admin, long userId) throws Exception {
        delete("/api/v1/members/" + userId, admin);
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", name + " " + System.nanoTime(), "category", "测试", "icon", "🧪",
                "systemPrompt", "你是测试 Agent", "skillKeys", List.of()), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/sessions",
                Map.of("title", "测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String awaitRun(String token, long runId) throws Exception {
        long deadline = System.currentTimeMillis() + 20_000;
        String status = "RUNNING";
        while (System.currentTimeMillis() < deadline) {
            HttpResponse<String> response = get("/api/v1/runs/" + runId, token);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            status = JSON.readTree(response.body()).path("status").asText();
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                return status;
            }
            Thread.sleep(100);
        }
        return status;
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        return sendJson(path, body, token, "POST");
    }

    private HttpResponse<String> sendJson(String path, Object body, String token, String method) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).DELETE();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
