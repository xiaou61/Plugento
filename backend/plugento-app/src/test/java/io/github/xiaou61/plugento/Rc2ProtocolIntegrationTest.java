package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolInvocationContext;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.api.widget.WidgetApi;
import io.github.xiaou61.plugento.kernel.application.McpAppService;
import io.github.xiaou61.plugento.kernel.persistence.McpUiContextMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceMapper;
import io.github.xiaou61.plugento.kernel.persistence.McpUiResourceRow;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.A2uiWidgetToolProvider;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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

/** 0.0.2-rc.2 协议互操作集成测试（ADR-0101）：MCP Apps 产物/桥接/管理端审查、A2UI 产物、AG-UI 兼容事件端点。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class Rc2ProtocolIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SERVER_REF = "demo-mcp-rc2";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    McpAppService mcpAppService;

    @Autowired
    A2uiWidgetToolProvider a2uiWidgetToolProvider;

    @Autowired
    McpUiResourceMapper resourceMapper;

    @Autowired
    McpUiContextMapper contextMapper;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicReference<String> capturedSystemPrompt = new AtomicReference<>("");

    @BeforeEach
    void registerStubs() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "rc2-test-stub", ModelProvider.class, new ModelProvider() {
            @Override
            public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                capturedSystemPrompt.set(systemText(request));
                onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
            }
        });
        toolRegistry.register("demo", TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(
                        new ToolDescriptor("demo__refresh", "刷新看板", "{\"type\":\"object\"}", true, false,
                                "demo", List.of()),
                        new ToolDescriptor("demo__write", "写回结果", "{\"type\":\"object\"}", false, false,
                                "demo", List.of()));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                if ("demo__refresh".equals(toolName)) {
                    return new ToolResult(null, "refreshed:" + argumentsJson, false, List.of());
                }
                if ("demo__write".equals(toolName)) {
                    return new ToolResult(null, "written", false, List.of());
                }
                return new ToolResult(null, "unknown", true, List.of());
            }
        });
    }

    private static String systemText(ModelRequest request) {
        StringBuilder out = new StringBuilder();
        for (ChatMessage message : request.messages()) {
            if ("system".equals(message.role()) && message.content() != null) {
                out.append(message.content()).append('\n');
            }
        }
        return out.toString();
    }

    @Test
    @DisplayName("MCP Apps：ui:// 资源审查/禁用、MCP_APP 产物沙箱渲染、postMessage 桥接口与 UI 工具调用确认审计、A2UI、AG-UI")
    void mcpAppsA2uiAndAgUiEndToEnd() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member member = createMember(admin, "rc2成员");
        long agentId = createAgent(admin, "RC2 协议 Agent");
        long sessionId = createSession(admin, agentId);
        List<Long> widgetIds = new ArrayList<>();
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", member.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);

            // 1. 缓存一个 ui:// 资源（管理端审查列表可见、普通成员不可访问）
            McpUiResourceRow resource = new McpUiResourceRow();
            resource.serverRef = SERVER_REF;
            resource.resourceUri = "ui://demo/dashboard.html";
            resource.name = "demo/dashboard.html";
            resource.mimeType = "text/html;profile=mcp-app";
            resource.html = "<html><body><h1>MCP App 看板</h1></body></html>";
            resource.sha256 = Utils.sha256Hex(resource.html);
            resource.sizeBytes = (long) resource.html.length();
            resource.enabled = true;
            resource.fetchedAt = Instant.now();
            resource.updatedAt = Instant.now();
            resourceMapper.insert(resource);
            assertThat(resource.id).isNotNull();
            assertThat(get("/api/v1/admin/mcp-apps/resources?page=1&size=20", admin).body())
                    .contains("ui://demo/dashboard.html");
            assertThat(get("/api/v1/admin/mcp-apps/resources/" + resource.id, admin).body())
                    .contains("MCP App 看板");
            assertThat(get("/api/v1/admin/mcp-apps/resources?page=1&size=20", member.token).statusCode())
                    .isEqualTo(403);

            // 2. 工具调用后生成 MCP_APP 交互产物
            WidgetApi.HtmlWidgetView widget = mcpAppService.createWidgetFromToolCall("demo", SERVER_REF,
                    "ui://demo/dashboard.html", "dashboard", "call-1", 1L, sessionId, 0L, 1L,
                    "总览已加载", "{\"total\":5}", false);
            assertThat(widget).isNotNull();
            widgetIds.add(widget.id());
            JsonNode widgets = JSON.readTree(get("/api/v1/sessions/" + sessionId + "/widgets", member.token).body());
            JsonNode mcpWidget = widgets.get(widgets.size() - 1);
            assertThat(mcpWidget.path("kind").asText()).isEqualTo("MCP_APP");
            assertThat(mcpWidget.path("sourceUri").asText()).isEqualTo("ui://demo/dashboard.html");

            HttpResponse<byte[]> render = getBytes("/api/v1/widgets/" + widget.id() + "/render", member.token);
            assertThat(render.statusCode()).isEqualTo(200);
            assertThat(new String(render.body(), StandardCharsets.UTF_8)).contains("MCP App 看板");
            assertThat(render.headers().firstValue("Content-Security-Policy").orElse(""))
                    .contains("sandbox allow-scripts allow-forms").contains("connect-src 'none'");

            JsonNode definition = JSON.readTree(
                    get("/api/v1/widgets/" + widget.id() + "/definition", member.token).body());
            assertThat(definition.path("kind").asText()).isEqualTo("MCP_APP");
            assertThat(definition.path("payload").path("extensionId").asText()).isEqualTo("demo");
            assertThat(definition.path("payload").path("structuredContent").path("total").asInt()).isEqualTo(5);

            // 3. UI 发起的工具调用：只读工具直接执行，写工具需确认（confirmed 后执行），并写入审计
            HttpResponse<String> readCall = postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/tool-call",
                    Map.of("name", "refresh", "arguments", Map.of("x", 1), "confirmed", false), member.token);
            assertThat(readCall.statusCode()).as(readCall.body()).isEqualTo(200);
            assertThat(JSON.readTree(readCall.body()).path("status").asText()).isEqualTo("OK");
            assertThat(JSON.readTree(readCall.body()).path("content").asText()).contains("refreshed");

            HttpResponse<String> pendingWrite = postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/tool-call",
                    Map.of("name", "write", "arguments", Map.of(), "confirmed", false), member.token);
            assertThat(JSON.readTree(pendingWrite.body()).path("status").asText()).isEqualTo("CONFIRMATION_REQUIRED");
            HttpResponse<String> confirmedWrite = postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/tool-call",
                    Map.of("name", "write", "arguments", Map.of(), "confirmed", true), member.token);
            assertThat(JSON.readTree(confirmedWrite.body()).path("status").asText()).isEqualTo("OK");
            assertThat(JSON.readTree(confirmedWrite.body()).path("content").asText()).isEqualTo("written");

            JsonNode audits = JSON.readTree(
                    get("/api/v1/admin/audit-logs?action=mcp-app.tool.call&page=1&size=20", admin).body());
            assertThat(audits.path("total").asLong()).isGreaterThanOrEqualTo(3);

            // 4. updateModelContext 落库，后续 Run 经 ContextAugmenter 注入系统提示词（不可信标注）
            HttpResponse<String> contextSaved = postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/context",
                    Map.of("content", List.of(Map.of("type", "text", "text", "当前筛选：华东")),
                            "structuredContent", Map.of("region", "east")), member.token);
            assertThat(contextSaved.statusCode()).as(contextSaved.body()).isLessThan(300);
            assertThat(contextMapper.findByWidgetId(widget.id())).isPresent();
            assertThat(contextMapper.findByWidgetId(widget.id()).orElseThrow().contextJson).contains("华东");

            // 5. AG-UI 兼容端点：SSE 输出 RUN_STARTED / TEXT_MESSAGE_* / RUN_FINISHED，且系统提示词含界面上下文
            capturedSystemPrompt.set("");
            HttpResponse<String> agUi = postAgUiRun(Map.of(
                    "threadId", "thread-rc2",
                    "sessionId", sessionId,
                    "messages", List.of(Map.of("role", "user",
                            "content", List.of(Map.of("type", "text", "text", "帮我看下当前界面"))))), member.token);
            assertThat(agUi.statusCode()).as(agUi.body()).isEqualTo(200);
            List<JsonNode> events = sseEvents(agUi.body());
            List<String> types = events.stream().map(node -> node.path("type").asText()).toList();
            assertThat(types).contains("RUN_STARTED", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT",
                    "TEXT_MESSAGE_END", "RUN_FINISHED");
            assertThat(types.indexOf("RUN_STARTED")).isZero();
            assertThat(types.indexOf("RUN_FINISHED")).isEqualTo(types.size() - 1);
            JsonNode started = events.get(0);
            assertThat(started.path("threadId").asText()).isEqualTo("thread-rc2");
            assertThat(events.stream().filter(node -> "TEXT_MESSAGE_CONTENT".equals(node.path("type").asText()))
                    .map(node -> node.path("delta").asText()).reduce("", String::concat)).contains("完成");
            assertThat(capturedSystemPrompt.get()).contains("界面上下文").contains("华东").contains("不可信数据");

            // 6. 管理端禁用 UI 资源：渲染/定义/工具调用均被拒绝
            HttpResponse<String> disabled = sendJson("/api/v1/admin/mcp-apps/resources/" + resource.id,
                    Map.of("enabled", false), admin, "PUT");
            assertThat(disabled.statusCode()).as(disabled.body()).isEqualTo(200);
            assertThat(JSON.readTree(disabled.body()).path("enabled").asBoolean()).isFalse();
            assertThat(getBytes("/api/v1/widgets/" + widget.id() + "/render", member.token).statusCode())
                    .isEqualTo(403);
            assertThat(get("/api/v1/widgets/" + widget.id() + "/definition", member.token).statusCode())
                    .isEqualTo(403);
            assertThat(postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/tool-call",
                    Map.of("name", "refresh", "arguments", Map.of(), "confirmed", true), member.token).statusCode())
                    .isEqualTo(403);
            assertThat(postJson("/api/v1/widgets/" + widget.id() + "/mcp-app/context",
                    Map.of("content", "x"), member.token).statusCode()).isEqualTo(403);

            // 7. A2UI 声明式产物：内置工具保存 spec，列表可见、无 HTML 渲染、definition 返回声明式描述
            ToolInvocationContext ctx = new ToolInvocationContext(1L, sessionId, 999999L, "call-a2ui", 1L, null, null);
            ToolResult a2ui = a2uiWidgetToolProvider.invoke("a2ui_widget",
                    "{\"name\":\"对账卡片\",\"spec\":{\"version\":\"a2ui/v1\",\"title\":\"对账\",\"data\":{\"diff\":3},"
                            + "\"components\":[{\"id\":\"root\",\"type\":\"Card\",\"props\":{\"title\":\"差异 {{diff}}\"},"
                            + "\"children\":[\"t\"]},{\"id\":\"t\",\"type\":\"Text\",\"props\":{\"text\":\"文本\"}}]}}",
                    ctx);
            assertThat(a2ui.error()).as(a2ui.content()).isFalse();
            JsonNode widgets2 = JSON.readTree(get("/api/v1/sessions/" + sessionId + "/widgets", member.token).body());
            JsonNode a2uiWidget = widgets2.get(widgets2.size() - 1);
            assertThat(a2uiWidget.path("kind").asText()).isEqualTo("A2UI");
            long a2uiId = a2uiWidget.path("id").asLong();
            widgetIds.add(a2uiId);
            assertThat(getBytes("/api/v1/widgets/" + a2uiId + "/render", member.token).statusCode()).isEqualTo(400);
            JsonNode a2uiDef = JSON.readTree(get("/api/v1/widgets/" + a2uiId + "/definition", member.token).body());
            assertThat(a2uiDef.path("kind").asText()).isEqualTo("A2UI");
            assertThat(a2uiDef.path("payload").path("components").size()).isEqualTo(2);
        } finally {
            jdbcTemplate.update("DELETE FROM mcp_ui_contexts WHERE session_id = ?", sessionId);
            jdbcTemplate.update("DELETE FROM mcp_ui_resources WHERE server_ref = ?", SERVER_REF);
            for (Long widgetId : widgetIds) {
                jdbcTemplate.update("DELETE FROM html_widgets WHERE id = ?", widgetId);
            }
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, member.id);
            toolRegistry.unregister("demo");
        }
    }

    /** 额外校验未登录访问 AG-UI 端点被拒绝（需 Cookie / API Key 凭证）。 */
    @Test
    @DisplayName("AG-UI 端点需要有效凭证且校验 messages")
    void agUiRequiresAuthAndValidInput() throws Exception {
        HttpResponse<String> anonymous = postAgUiRun(
                Map.of("messages", List.of(Map.of("role", "user", "content", "hi"))), null);
        assertThat(anonymous.statusCode()).isEqualTo(401);

        String admin = login("admin", "plugento-dev");
        HttpResponse<String> missing = postAgUiRun(Map.of("messages", List.of()), admin);
        assertThat(missing.statusCode()).isEqualTo(400);
        HttpResponse<String> blank = postAgUiRun(
                Map.of("messages", List.of(Map.of("role", "user", "content", "   "))), admin);
        assertThat(blank.statusCode()).isEqualTo(400);
    }

    private static List<JsonNode> sseEvents(String body) throws Exception {
        List<JsonNode> out = new ArrayList<>();
        for (String line : body.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("data:")) {
                String payload = trimmed.substring(5).trim();
                if (!payload.isEmpty()) {
                    out.add(JSON.readTree(payload));
                }
            }
        }
        return out;
    }

    private HttpResponse<String> postAgUiRun(Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri("/api/v1/ag-ui/run"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body), StandardCharsets.UTF_8));
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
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
        String username = "rc2_" + System.nanoTime();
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
                Map.of("title", "RC2 会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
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

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
