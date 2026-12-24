package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import io.github.xiaou61.plugento.kernel.api.core.ToolResult;
import io.github.xiaou61.plugento.kernel.api.extension.TrustLevel;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.api.tool.ToolGateway;
import io.github.xiaou61.plugento.kernel.api.tool.ToolProvider;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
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

/** rc.3 渐进披露（ADR-0035）：工具命名空间发现与按需展开、技能大纲与 skill_read、预算 Trace 与平台设置。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ProgressiveDisclosureIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN = "prog-test-plugin";
    private static final String OTHER_PLUGIN = "prog-other-plugin";
    private static final String READ_TOOL = PLUGIN + "__read_data";
    private static final String WRITE_TOOL = PLUGIN + "__write_data";
    private static final String OTHER_TOOL = OTHER_PLUGIN + "__ping";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    ToolGateway toolGateway;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<ModelRequest> captured = Collections.synchronizedList(new ArrayList<>());
    private final Queue<Function<ModelRequest, ModelChunk>> script = new ConcurrentLinkedQueue<>();
    private final AtomicInteger readInvocations = new AtomicInteger();
    private final AtomicInteger writeInvocations = new AtomicInteger();
    private final AtomicInteger otherInvocations = new AtomicInteger();

    @BeforeEach
    void setUp() {
        captured.clear();
        script.clear();
        readInvocations.set(0);
        writeInvocations.set(0);
        otherInvocations.set(0);

        toolRegistry.register(PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(
                        new ToolDescriptor(READ_TOOL, "读取测试数据（只读）",
                                "{\"type\":\"object\",\"properties\":{\"q\":{\"type\":\"string\"}}}",
                                true, false, PLUGIN),
                        new ToolDescriptor(WRITE_TOOL, "写入测试数据（破坏性）",
                                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}}}",
                                false, true, PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                if (WRITE_TOOL.equals(toolName)) {
                    writeInvocations.incrementAndGet();
                    return new ToolResult(null, "write-ok", false, List.of());
                }
                readInvocations.incrementAndGet();
                return new ToolResult(null, "read-ok", false, List.of());
            }
        });
        toolRegistry.register(OTHER_PLUGIN, TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(OTHER_TOOL, "其他插件工具（只读）", "{}", true, false, OTHER_PLUGIN));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                otherInvocations.incrementAndGet();
                return new ToolResult(null, "other-ok", false, List.of());
            }
        });
        slotRegistry.register(SlotType.MODEL_PROVIDER, "prog-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        captured.add(request);
                        Function<ModelRequest, ModelChunk> step = script.poll();
                        if (step == null) {
                            onChunk.accept(new ModelChunk("完成", List.of(), false, null, null));
                            onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
                            return;
                        }
                        ModelChunk chunk = step.apply(request);
                        onChunk.accept(chunk);
                        if (!chunk.done()) {
                            onChunk.accept(new ModelChunk("", List.of(), true, 1, 1));
                        }
                    }
                });
    }

    @AfterEach
    void tearDown() {
        toolRegistry.unregister(PLUGIN);
        toolRegistry.unregister(OTHER_PLUGIN);
        jdbcTemplate.update(
                "DELETE FROM workspace_settings WHERE setting_key IN ('tools.progressive','skills.progressive','tools.catalogMaxTokens')");
    }

    private static ModelChunk callTool(String toolCallId, String name, String argumentsJson) {
        return new ModelChunk("", List.of(new ToolCall(toolCallId, name, argumentsJson)), true, 3, 2);
    }

    private static List<String> toolNames(ModelRequest request) {
        return request.tools().stream().map(ToolDescriptor::name).toList();
    }

    private static String lastToolMessage(ModelRequest request) {
        List<io.github.xiaou61.plugento.kernel.api.core.ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("tool".equals(messages.get(i).role())) {
                return messages.get(i).content();
            }
        }
        return "";
    }

    private void putSettings(String admin, Map<String, Object> values) throws Exception {
        HttpResponse<String> response = sendJson("/api/v1/admin/settings", Map.of("values", values), admin, "PUT");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    }

    @Test
    @DisplayName("tools.progressive 默认关闭：行为与既有全量下发一致，budget 记录 full 模式")
    void progressiveToolsDisabledByDefault() throws Exception {
        String admin = login();
        long agentId = createAgent(admin, "渐进披露默认关闭 Agent", null);
        long sessionId = createSession(admin, agentId);
        long runId = -1;
        try {
            runId = startAndAwait(admin, sessionId, "看看工具", null);
            ModelRequest first = captured.get(0);
            List<String> names = toolNames(first);
            assertThat(names).contains(READ_TOOL, WRITE_TOOL, OTHER_TOOL);
            assertThat(names).noneMatch(name -> name.equals("tool_search") || name.equals("tool_describe")
                    || name.equals("skill_read"));
            assertThat(first.messages().get(0).content()).doesNotContain("【可用工具目录】");

            String payload = TraceTestSupport.awaitQuery(jdbcTemplate,
                    "SELECT payload_json FROM trace_events WHERE run_id = ? AND type = 'context.budget' LIMIT 1",
                    runId);
            JsonNode budget = JSON.readTree(payload);
            assertThat(budget.path("toolsDisclosureMode").asText()).isEqualTo("full");
            assertThat(budget.path("toolsSchemaTokens").asInt()).isPositive();
            assertThat(budget.path("toolsTotalAvailable").asInt()).isGreaterThanOrEqualTo(names.size());
            assertThat(budget.path("toolsPinnedCount").asInt()).isEqualTo(names.size());
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            if (runId > 0) {
                toolGateway.disclosedTools(String.valueOf(runId), "1");
            }
        }
    }

    @Test
    @DisplayName("tools.progressive 开启：初始仅常驻+发现工具，tool_search/tool_describe 按需展开并受授权过滤")
    void progressiveToolsSearchDescribeAndDisclosure() throws Exception {
        String admin = login();
        long workspaceId = JSON.readTree(get("/api/v1/auth/me", admin).body()).path("workspaceId").asLong();
        putSettings(admin, Map.of("tools.progressive", true));
        long agentId = createAgent(admin, "渐进披露工具 Agent", List.of(PLUGIN));
        long sessionId = createSession(admin, agentId);
        long runId = -1;
        try {
            script.add(req -> callTool("c1", "tool_search", "{\"query\":\"read_data\"}"));
            script.add(req -> callTool("c2", "tool_search", "{\"namespace\":\"" + PLUGIN + "\"}"));
            script.add(req -> callTool("c3", "tool_describe", "{\"names\":[\"" + WRITE_TOOL + "\"]}"));
            script.add(req -> callTool("c4", "tool_describe", "{\"names\":[\"" + OTHER_TOOL + "\"]}"));
            runId = startAndAwait(admin, sessionId, "找一下工具", null);

            // 初始工具清单：仅模块内置（发现工具）+ 点名技能声明工具；未点名技能的插件工具折叠进目录
            ModelRequest initial = captured.get(0);
            List<String> initialNames = toolNames(initial);
            assertThat(initialNames).contains("tool_search", "tool_describe");
            assertThat(initialNames).noneMatch(name -> name.startsWith(PLUGIN + "__")
                    || name.startsWith(OTHER_PLUGIN + "__"));
            String systemPrompt = initial.messages().get(0).content();
            assertThat(systemPrompt).contains("【可用工具目录】");
            assertThat(systemPrompt).contains("- " + PLUGIN + "：2 个工具，如 read_data、write_data");
            assertThat(systemPrompt).doesNotContain(OTHER_PLUGIN); // 不在该 Agent pluginKeys 内，不出现也不可搜

            // tool_search(query) 返回完整描述并登记进本 Run 已披露集 → 下一步工具清单出现 read_data（schema 完整）
            assertThat(captured).hasSizeGreaterThanOrEqualTo(2);
            assertThat(lastToolMessage(captured.get(1))).contains(READ_TOOL).contains("inputSchemaJson");
            List<String> afterSearch = toolNames(captured.get(1));
            assertThat(afterSearch).contains(READ_TOOL);
            assertThat(afterSearch).doesNotContain(WRITE_TOOL);
            ToolDescriptor disclosed = captured.get(1).tools().stream()
                    .filter(tool -> READ_TOOL.equals(tool.name())).findFirst().orElseThrow();
            assertThat(disclosed.inputSchemaJson()).contains("\"q\"");
            assertThat(disclosed.readOnly()).isTrue();

            // 命名空间索引只列名字与描述（不登记）：工具消息包含 write_data，但下一步仍不出现 write_data
            assertThat(lastToolMessage(captured.get(2))).contains(WRITE_TOOL).contains("description");
            assertThat(toolNames(captured.get(2))).doesNotContain(WRITE_TOOL);

            // tool_describe 成功 → 下一步展开 write_data
            List<String> afterDescribe = toolNames(captured.get(3));
            assertThat(afterDescribe).contains(WRITE_TOOL, READ_TOOL);
            assertThat(lastToolMessage(captured.get(3))).contains(WRITE_TOOL);

            // 未授权（不在 pluginKeys）与不存在统一错误；不登记、不出现
            assertThat(lastToolMessage(captured.get(4))).contains("\"error\":\"工具不存在或未授权\"");
            assertThat(toolNames(captured.get(4))).doesNotContain(OTHER_TOOL);

            // Run 终态后已披露集清理
            assertThat(toolGateway.disclosedTools(String.valueOf(runId), String.valueOf(workspaceId))).isEmpty();

            String payload = TraceTestSupport.awaitQuery(jdbcTemplate,
                    "SELECT payload_json FROM trace_events WHERE run_id = ? AND type = 'context.budget' LIMIT 1",
                    runId);
            JsonNode budget = JSON.readTree(payload);
            assertThat(budget.path("toolsDisclosureMode").asText()).isEqualTo("progressive");
            assertThat(budget.path("toolsPinnedCount").asInt()).isEqualTo(initialNames.size());
            assertThat(budget.path("toolsTotalAvailable").asInt())
                    .isGreaterThanOrEqualTo(initialNames.size() + 2); // 至少两个插件工具被折叠
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("未 describe 直接调用：已授权工具照常执行，未授权工具仍被 pluginKeys 拒绝")
    void directCallKeepsGatewayChecks() throws Exception {
        String admin = login();
        putSettings(admin, Map.of("tools.progressive", true));
        long agentId = createAgent(admin, "渐进披露直调 Agent", List.of(PLUGIN));
        long sessionId = createSession(admin, agentId);
        try {
            script.add(req -> callTool("d1", READ_TOOL, "{}"));
            script.add(req -> callTool("d2", OTHER_TOOL, "{}"));
            startAndAwait(admin, sessionId, "直接调用工具", null);

            assertThat(readInvocations.get()).isEqualTo(1);
            assertThat(otherInvocations.get()).isZero();
            assertThat(toolNames(captured.get(0))).doesNotContain(READ_TOOL);
            // 直接调用不会把工具登记为已披露
            assertThat(toolNames(captured.get(1))).doesNotContain(READ_TOOL);
            assertThat(lastToolMessage(captured.get(1))).contains("read-ok");
            assertThat(lastToolMessage(captured.get(2))).contains("TOOL_NOT_ALLOWED");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("skills.progressive 开启：未点名绑定技能只注入大纲，skill_read 按章节读取且限定绑定范围")
    void skillsProgressiveOutlineAndSkillReadScope() throws Exception {
        String admin = login();
        putSettings(admin, Map.of("skills.progressive", true));
        String keyA = "prog-skill-a-" + System.nanoTime();
        String keyB = "prog-skill-b-" + System.nanoTime();
        String keyC = "prog-skill-c-" + System.nanoTime();
        long skillA = createSkill(admin, keyA, "技能甲", "甲技能描述", """
                # 总则
                基础说明
                ## 检查清单
                - 复核金额
                ### 子项
                细节内容
                ## 输出格式
                输出 JSON
                """);
        long skillB = createSkill(admin, keyB, "技能乙", "乙技能描述", """
                ## 汇总
                汇总正文内容
                """);
        long skillC = createSkill(admin, keyC, "技能丙", "丙技能描述", """
                ## 丙章节
                丙技能正文
                """);
        long agentId = -1;
        long sessionId = -1;
        long session2Id = -1;
        try {
            agentId = createAgent(admin, "渐进披露技能 Agent", null, List.of(keyA, keyB));
            sessionId = createSession(admin, agentId);
            script.add(req -> callTool("s1", "skill_read", "{\"skillKey\":\"" + keyA + "\"}"));
            script.add(req -> callTool("s2", "skill_read",
                    "{\"skillKey\":\"" + keyA + "\",\"section\":\"检查清单\"}"));
            script.add(req -> callTool("s3", "skill_read", "{\"skillKey\":\"" + keyC + "\"}"));
            startAndAwait(admin, sessionId, "按技能处理", null);

            ModelRequest initial = captured.get(0);
            String systemPrompt = initial.messages().get(0).content();
            assertThat(systemPrompt).contains("- " + keyA + "（技能甲）：甲技能描述；章节：检查清单 / 输出格式");
            assertThat(systemPrompt).contains("- " + keyB + "（技能乙）：乙技能描述；章节：汇总");
            assertThat(systemPrompt).doesNotContain("复核金额").doesNotContain("输出 JSON").doesNotContain("汇总正文内容");
            assertThat(toolNames(initial)).contains("skill_read");

            // skill_read 无 section：大纲 + 正文
            String fullRead = lastToolMessage(captured.get(1));
            assertThat(fullRead).contains("大纲：").contains("复核金额").contains("细节内容");
            // 按二级标题读章节（含三级子节），不含其他章节
            String sectionRead = lastToolMessage(captured.get(2));
            assertThat(sectionRead).contains("复核金额").contains("细节内容")
                    .doesNotContain("输出 JSON").doesNotContain("基础说明");
            // 未绑定技能统一「技能不存在或未绑定」
            assertThat(lastToolMessage(captured.get(3))).contains("\"error\":\"技能不存在或未绑定\"");

            // 本次请求点名的技能全文注入（即使不在 Agent 绑定里），其他绑定技能仍为大纲
            session2Id = createSession(admin, agentId);
            script.add(req -> callTool("s4", "skill_read", "{\"skillKey\":\"" + keyC + "\"}"));
            runWithSkill(admin, session2Id, "用丙技能", keyC);
            String runPrompt = captured.get(4).messages().get(0).content();
            assertThat(runPrompt).contains("丙技能正文");
            assertThat(runPrompt).contains("- " + keyA + "（技能甲）：").doesNotContain("复核金额");
            assertThat(lastToolMessage(captured.get(5))).contains("丙技能正文");
        } finally {
            if (sessionId > 0) {
                delete("/api/v1/sessions/" + sessionId, admin);
            }
            if (session2Id > 0) {
                delete("/api/v1/sessions/" + session2Id, admin);
            }
            if (agentId > 0) {
                delete("/api/v1/agent-profiles/" + agentId, admin);
            }
            delete("/api/v1/admin/skills/" + skillA, admin);
            delete("/api/v1/admin/skills/" + skillB, admin);
            delete("/api/v1/admin/skills/" + skillC, admin);
        }
    }

    @Test
    @DisplayName("平台设置：disclosure 分组白名单、取值校验与 settings.update 审计")
    void disclosureSettingsWhitelistAndAudit() throws Exception {
        String admin = login();
        HttpResponse<String> view = get("/api/v1/admin/settings", admin);
        assertThat(view.statusCode()).isEqualTo(200);
        JsonNode group = null;
        for (JsonNode item : JSON.readTree(view.body()).path("groups")) {
            if ("disclosure".equals(item.path("key").asText())) {
                group = item;
            }
        }
        assertThat(group).isNotNull();
        assertThat(group.path("title").asText()).isEqualTo("渐进披露");
        Map<String, JsonNode> items = new LinkedHashMap<>();
        for (JsonNode item : group.path("items")) {
            items.put(item.path("key").asText(), item);
        }
        assertThat(items.keySet()).containsExactly("tools.progressive", "skills.progressive", "tools.catalogMaxTokens");
        assertThat(items.get("tools.progressive").path("defaultValue").asBoolean()).isFalse();
        assertThat(items.get("skills.progressive").path("defaultValue").asBoolean()).isFalse();
        assertThat(items.get("tools.catalogMaxTokens").path("defaultValue").asInt()).isEqualTo(1500);
        assertThat(items.get("tools.catalogMaxTokens").path("min").asInt()).isEqualTo(200);
        assertThat(items.get("tools.catalogMaxTokens").path("max").asInt()).isEqualTo(8000);

        HttpResponse<String> badType = sendJson("/api/v1/admin/settings",
                Map.of("values", Map.of("tools.progressive", "yes")), admin, "PUT");
        assertThat(badType.statusCode()).isEqualTo(400);
        HttpResponse<String> badRange = sendJson("/api/v1/admin/settings",
                Map.of("values", Map.of("tools.catalogMaxTokens", 100)), admin, "PUT");
        assertThat(badRange.statusCode()).isEqualTo(400);
        assertThat(badRange.body()).contains("200").contains("8000");

        putSettings(admin, Map.of("tools.progressive", true, "tools.catalogMaxTokens", 500));
        JsonNode saved = JSON.readTree(get("/api/v1/admin/settings", admin).body());
        JsonNode savedDisclosure = null;
        for (JsonNode item : saved.path("groups")) {
            if ("disclosure".equals(item.path("key").asText())) {
                savedDisclosure = item;
            }
        }
        assertThat(savedDisclosure).isNotNull();
        for (JsonNode item : savedDisclosure.path("items")) {
            if ("tools.progressive".equals(item.path("key").asText())) {
                assertThat(item.path("value").asBoolean()).isTrue();
                assertThat(item.path("overridden").asBoolean()).isTrue();
            }
            if ("tools.catalogMaxTokens".equals(item.path("key").asText())) {
                assertThat(item.path("value").asInt()).isEqualTo(500);
            }
        }
        JsonNode logs = JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=settings.update", admin)
                .body());
        assertThat(logs.path("items").toString()).contains("tools.progressive").contains("tools.catalogMaxTokens");
    }

    // ---------- helpers ----------

    private long runWithSkill(String admin, long sessionId, String content, String skillKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        body.put("skillKey", skillKey);
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs", body, admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();
        assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
        return runId;
    }

    private long startAndAwait(String admin, long sessionId, String content, String skillKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("content", content);
        if (skillKey != null) {
            body.put("skillKey", skillKey);
        }
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs", body, admin);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        long runId = JSON.readTree(started.body()).path("id").asLong();
        assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
        return runId;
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

    private long createSkill(String admin, String key, String name, String description, String promptMd)
            throws Exception {
        HttpResponse<String> created = postJson("/api/v1/admin/skills", Map.of(
                "key", key, "name", name, "description", description, "promptMd", promptMd), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createAgent(String admin, String name, List<String> pluginKeys) throws Exception {
        return createAgent(admin, name, pluginKeys, List.of());
    }

    private long createAgent(String admin, String name, List<String> pluginKeys, List<String> skillKeys)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name + " " + System.nanoTime());
        body.put("category", "测试");
        body.put("icon", "🧪");
        body.put("systemPrompt", "你是渐进披露测试 Agent");
        body.put("skillKeys", skillKeys);
        if (pluginKeys != null) {
            body.put("pluginKeys", pluginKeys);
        }
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String admin, long agentId) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/sessions",
                Map.of("title", "渐进披露测试会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String login() throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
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
