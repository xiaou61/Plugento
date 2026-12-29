package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.application.ArtifactCollector;
import io.github.xiaou61.plugento.kernel.api.core.ChatMessage;
import io.github.xiaou61.plugento.kernel.api.core.ToolCall;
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
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.kernel.tool.ToolRegistry;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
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

/** rc.3 团队协作会话 Phase A：角色量表、委托身份（发起人）、成员管理、文件与 Run 权限收口（ADR-0034）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SessionCollaborationIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WHOAMI_TOOL = "collab-test-plugin__whoami";
    private static final String WRITE_TOOL = "collab-confirm-plugin__write";

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    ToolRegistry toolRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    ArtifactCollector artifactCollector;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicReference<String> callToolName = new AtomicReference<>();
    private final AtomicReference<Long> toolContextUserId = new AtomicReference<>();
    private final AtomicInteger writeToolInvocations = new AtomicInteger();
    private volatile String blockContent;
    private volatile CountDownLatch blockLatch;
    private final ConcurrentLinkedQueue<ModelRequest> captured = new ConcurrentLinkedQueue<>();

    @BeforeEach
    void registerStubs() {
        captured.clear();
        callToolName.set(null);
        toolContextUserId.set(null);
        writeToolInvocations.set(0);
        blockContent = null;
        blockLatch = null;

        toolRegistry.register("collab-test-plugin", TrustLevel.BUILTIN, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(WHOAMI_TOOL, "返回调用者 userId", "{}",
                        true, false, "collab-test-plugin"));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                return invoke(toolName, argumentsJson, null);
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson, ToolInvocationContext context) {
                toolContextUserId.set(context == null ? null : context.userId());
                return new ToolResult(null, "调用者=" + (context == null ? "null" : context.userId()), false, List.of());
            }
        });
        toolRegistry.register("collab-confirm-plugin", TrustLevel.COMMUNITY, new ToolProvider() {
            @Override
            public List<ToolDescriptor> listTools() {
                return List.of(new ToolDescriptor(WRITE_TOOL, "写操作（需确认）", "{}",
                        false, true, "collab-confirm-plugin"));
            }

            @Override
            public ToolResult invoke(String toolName, String argumentsJson) {
                writeToolInvocations.incrementAndGet();
                return new ToolResult(null, "已写入", false, List.of());
            }
        });

        slotRegistry.register(SlotType.MODEL_PROVIDER, "collab-test-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        captured.add(request);
                        String lastUser = lastUserContent(request);
                        if (blockContent != null && lastUser.contains(blockContent)) {
                            CountDownLatch latch = blockLatch;
                            if (latch != null) {
                                try {
                                    latch.await(15, TimeUnit.SECONDS);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        }
                        boolean hasToolMessage = request.messages().stream()
                                .anyMatch(message -> "tool".equals(message.role()));
                        String toolName = callToolName.get();
                        if (toolName != null && !hasToolMessage) {
                            onChunk.accept(new ModelChunk("", List.of(new ToolCall("call_1", toolName, "{}")),
                                    true, 3, 2));
                            return;
                        }
                        onChunk.accept(new ModelChunk("回答：" + lastUser, List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("", List.of(), true, 2, 2));
                    }
                });
    }

    private static String lastUserContent(ModelRequest request) {
        List<ChatMessage> messages = request.messages();
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) {
                return messages.get(i).content();
            }
        }
        return "";
    }

    @Test
    @DisplayName("共享角色、成员目录、委托身份与 Run/文件权限收口")
    void sharingRolesDelegatedIdentityAndFileScope() throws Exception {
        String admin = login("admin", "plugento-dev");
        JsonNode adminMe = JSON.readTree(get("/api/v1/auth/me", admin).body());
        long adminId = adminMe.path("id").asLong();
        String adminName = adminMe.path("displayName").asText();

        Member m1 = createMember(admin, "甲");
        Member m2 = createMember(admin, "乙");
        Member m3 = createMember(admin, "丙");
        Member outsider = createMember(admin, "丁");
        long agentId = createAgent(admin, List.of("collab-test-plugin"));
        long sessionId = createSession(admin, agentId);
        try {
            // 初始会话视图带所有者、角色与成员数
            JsonNode created = JSON.readTree(get("/api/v1/sessions/" + sessionId, admin).body());
            assertThat(created.path("session").path("ownerUserId").asLong()).isEqualTo(adminId);
            assertThat(created.path("session").path("ownerName").asText()).isEqualTo(adminName);
            assertThat(created.path("session").path("role").asText()).isEqualTo("OWNER");
            assertThat(created.path("session").path("memberCount").asInt()).isEqualTo(1);

            // 成员目录：登录即可访问，只回 id/displayName，按显示名/用户名模糊匹配
            HttpResponse<String> directory = get("/api/v1/member-directory?q=" + encode(m1.displayName), m1.token);
            assertThat(directory.statusCode()).as(directory.body()).isEqualTo(200);
            JsonNode directoryItems = JSON.readTree(directory.body());
            assertThat(directoryItems.isArray()).isTrue();
            JsonNode found = null;
            for (JsonNode item : directoryItems) {
                assertThat(item.path("username").isMissingNode()).isTrue();
                assertThat(item.path("role").isMissingNode()).isTrue();
                if (item.path("id").asLong() == m1.id) {
                    found = item;
                }
            }
            assertThat(found).isNotNull();
            assertThat(found.path("displayName").asText()).isEqualTo(m1.displayName);
            assertThat(get("/api/v1/member-directory", outsider.token).statusCode()).isEqualTo(200);

            // 非成员（含未被分享的成员）一律 404，不泄露存在性
            assertThat(get("/api/v1/sessions/" + sessionId, m1.token).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/sessions/" + sessionId + "/members", m1.token).statusCode()).isEqualTo(404);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/runs", Map.of("content", "hi"), m1.token)
                    .statusCode()).isEqualTo(404);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "VIEWER"), m1.token).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/runs/99999999", m1.token).statusCode()).isEqualTo(404);

            // Owner 分享 Viewer；非法角色与跨工作区/无效用户 400
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "OWNER"), admin).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", 99999999, "role", "VIEWER"), admin).statusCode()).isEqualTo(400);
            HttpResponse<String> shared = postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "VIEWER"), admin);
            assertThat(shared.statusCode()).as(shared.body()).isEqualTo(200);
            JsonNode sharedView = JSON.readTree(shared.body());
            assertThat(sharedView.path("myRole").asText()).isEqualTo("OWNER");
            assertThat(sharedView.path("owner").path("userId").asLong()).isEqualTo(adminId);
            assertThat(sharedView.path("members").get(0).path("userId").asLong()).isEqualTo(m1.id);
            assertThat(sharedView.path("members").get(0).path("role").asText()).isEqualTo("VIEWER");

            // Viewer：可看会话/成员并可被列表与搜索列出，但写操作 403
            JsonNode m1Detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, m1.token).body());
            assertThat(m1Detail.path("session").path("role").asText()).isEqualTo("VIEWER");
            assertThat(m1Detail.path("session").path("memberCount").asInt()).isEqualTo(2);
            assertThat(m1Detail.path("session").path("ownerName").asText()).isEqualTo(adminName);
            JsonNode m1List = JSON.readTree(get("/api/v1/sessions?page=1&size=100", m1.token).body());
            assertThat(m1List.path("items").toString()).contains("\"role\":\"VIEWER\"")
                    .contains("\"ownerName\":\"" + adminName + "\"");
            HttpResponse<String> m1Search = get("/api/v1/sessions/search?q=" + encode("共享测试"), m1.token);
            assertThat(m1Search.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(m1Search.body()).path("items").toString()).contains("\"role\":\"VIEWER\"");
            assertThat(get("/api/v1/sessions/" + sessionId + "/members", m1.token).body()).contains("\"myRole\":\"VIEWER\"");
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/runs", Map.of("content", "hi"), m1.token)
                    .statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/context/reset", Map.of(), m1.token)
                    .statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/regenerate", Map.of(), m1.token).statusCode())
                    .isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/fork", Map.of(), m1.token).statusCode())
                    .isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), m1.token).statusCode()).isEqualTo(403);
            assertThat(sendJson("/api/v1/sessions/" + sessionId + "/members/" + m1.id,
                    Map.of("role", "EDITOR"), m1.token, "PATCH").statusCode()).isEqualTo(403);
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/" + m1.id, m1.token).statusCode())
                    .isEqualTo(403);
            assertThat(delete("/api/v1/sessions/" + sessionId, m1.token).statusCode()).isEqualTo(403);

            // 重复添加同一成员按改角色处理；再加入 Participant / Editor
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m3.id, "role", "EDITOR"), admin).statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(get("/api/v1/sessions/" + sessionId, m1.token).body())
                    .path("session").path("role").asText()).isEqualTo("PARTICIPANT");
            assertThat(JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=session.member.add", admin)
                    .body()).path("items").toString()).contains("userId\\\":" + m1.id);
            assertThat(JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=session.member.update", admin)
                    .body()).path("items").toString()).contains("session.member.update")
                    .contains("userId\\\":" + m1.id).contains("PARTICIPANT");

            // 委托身份：Participant 发起的 Run 记 initiator，工具上下文 userId 取发起人，事件带发送人
            callToolName.set(WHOAMI_TOOL);
            long m1RunId = startAndAwait(m1.token, sessionId, "查一下");
            assertThat(jdbcTemplate.queryForObject("SELECT initiator_user_id FROM runs WHERE id = ?", Long.class, m1RunId))
                    .isEqualTo(m1.id);
            assertThat(toolContextUserId.get()).isEqualTo(m1.id);
            JsonNode m1Events = JSON.readTree(get("/api/v1/sessions/" + sessionId, m1.token).body()).path("events");
            JsonNode userEvent = null;
            String toolResultContent = null;
            for (JsonNode event : m1Events) {
                if ("USER_MESSAGE".equals(event.path("type").asText())) {
                    userEvent = event;
                }
                if ("TOOL_RESULT".equals(event.path("type").asText())) {
                    toolResultContent = event.path("payload").asText();
                }
            }
            assertThat(userEvent).isNotNull();
            JsonNode userPayload = JSON.readTree(userEvent.path("payload").asText());
            assertThat(userPayload.path("senderId").asLong()).isEqualTo(m1.id);
            assertThat(userPayload.path("senderName").asText()).isEqualTo(m1.displayName);
            assertThat(toolResultContent).contains("调用者=" + m1.id);
            callToolName.set(null);

            // 取消规则：Participant 只能取消自己发起的 Run；Editor 可取消任意 Run
            blockLatch = new CountDownLatch(1);
            blockContent = "长任务";
            long m2RunId = startRun(m2.token, sessionId, "长任务", List.of());
            awaitStatus(m2.token, m2RunId, "WAITING_CONFIRMATION", "RUNNING");
            assertThat(postJson("/api/v1/runs/" + m2RunId + "/cancel", Map.of(), m1.token).statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/runs/" + m2RunId + "/cancel", Map.of(), outsider.token).statusCode())
                    .isEqualTo(404);
            // 运行中再发一条入队，本人（Participant）可取消自己的排队项
            HttpResponse<String> queued = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "排队的问题"), m1.token);
            assertThat(queued.statusCode()).as(queued.body()).isEqualTo(200);
            long queuedRunId = JSON.readTree(queued.body()).path("id").asLong();
            assertThat(postJson("/api/v1/runs/" + queuedRunId + "/cancel", Map.of(), m1.token).statusCode())
                    .isEqualTo(200);
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class, queuedRunId))
                    .isEqualTo("CANCELLED");
            // Editor 取消他人运行
            assertThat(postJson("/api/v1/runs/" + m2RunId + "/cancel", Map.of(), m3.token).statusCode()).isEqualTo(200);
            blockLatch.countDown();
            blockContent = null;
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class, m2RunId))
                    .isEqualTo("CANCELLED");

            // 重新生成：Editor 可执行，新 Run 发起人取原提问发送人（m2）
            HttpResponse<String> regenerated = postJson("/api/v1/sessions/" + sessionId + "/regenerate", Map.of(),
                    m3.token);
            assertThat(regenerated.statusCode()).as(regenerated.body()).isEqualTo(200);
            long regeneratedRunId = JSON.readTree(regenerated.body()).path("id").asLong();
            assertThat(awaitRun(m3.token, regeneratedRunId)).isEqualTo("COMPLETED");
            assertThat(jdbcTemplate.queryForObject("SELECT initiator_user_id FROM runs WHERE id = ?", Long.class,
                    regeneratedRunId)).isEqualTo(m2.id);

            // 分叉（创建分支）：Editor 可执行，分支归创建者并继承父会话成员（父 Owner 自动为分支 EDITOR，ADR-0055）
            HttpResponse<String> forked = postJson("/api/v1/sessions/" + sessionId + "/fork", Map.of(), m3.token);
            assertThat(forked.statusCode()).as(forked.body()).isEqualTo(200);
            JsonNode forkView = JSON.readTree(forked.body());
            long forkId = forkView.path("id").asLong();
            assertThat(forkView.path("ownerUserId").asLong()).isEqualTo(m3.id);
            assertThat(forkView.path("role").asText()).isEqualTo("OWNER");
            assertThat(forkView.path("parentSessionId").asLong()).isEqualTo(sessionId);
            assertThat(forkView.path("branchStatus").asText()).isEqualTo("ACTIVE");
            assertThat(forkView.path("memberCount").asInt()).isEqualTo(4);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM session_members WHERE session_id = ?",
                    Integer.class, forkId)).isEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT role FROM session_members WHERE session_id = ? AND user_id = ?", String.class, forkId,
                    adminId)).isEqualTo("EDITOR");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM session_members WHERE session_id = ? AND user_id = ?", Integer.class,
                    forkId, m3.id)).isZero();
            assertThat(delete("/api/v1/sessions/" + forkId, m3.token).statusCode()).isEqualTo(204);

            // 文件可见性：绑定会话的文件仅成员可下载；未绑定会话的上传件保持同工作区可下载
            long boundFileId = uploadFile(m2.token, "shared.txt", "共享附件内容");
            long attachRunId = startRun(m2.token, sessionId, "带附件", List.of(boundFileId));
            assertThat(awaitRun(m2.token, attachRunId)).isEqualTo("COMPLETED");
            assertThat(jdbcTemplate.queryForObject("SELECT session_id FROM files WHERE id = ?", Long.class, boundFileId))
                    .isEqualTo(sessionId);
            assertThat(getBytes("/api/v1/files/" + boundFileId + "/content", m1.token).statusCode()).isEqualTo(200);
            assertThat(getBytes("/api/v1/files/" + boundFileId + "/content", admin).statusCode()).isEqualTo(200);
            assertThat(getBytes("/api/v1/files/" + boundFileId + "/content", outsider.token).statusCode())
                    .isEqualTo(404);
            long looseFileId = uploadFile(m2.token, "loose.txt", "未绑定附件");
            assertThat(getBytes("/api/v1/files/" + looseFileId + "/content", outsider.token).statusCode())
                    .isEqualTo(200);

            // 引用（需 Run 可见）：非成员 404、成员可看（知识库模块关闭时 404 也可接受，先触达鉴权）
            assertThat(get("/api/v1/runs/" + m1RunId, m1.token).statusCode()).isEqualTo(200);
            assertThat(get("/api/v1/runs/" + m1RunId, outsider.token).statusCode()).isEqualTo(404);

            // 移除成员：取消其运行中的 Run（含排队），写 NOTICE(member-removed)，后续 404
            blockLatch = new CountDownLatch(1);
            blockContent = "被移除前的任务";
            long m2BlockedRun = startRun(m2.token, sessionId, "被移除前的任务", List.of());
            awaitStatus(m2.token, m2BlockedRun, "WAITING_CONFIRMATION", "RUNNING");
            long m1QueuedRun = startRun(m1.token, sessionId, "移除后应继续执行", List.of());
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class, m1QueuedRun))
                    .isEqualTo("QUEUED");
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/" + m2.id, admin).statusCode())
                    .isEqualTo(204);
            assertThat(jdbcTemplate.queryForObject("SELECT status FROM runs WHERE id = ?", String.class, m2BlockedRun))
                    .isEqualTo("CANCELLED");
            String removedNotice = jdbcTemplate.queryForList(
                    "SELECT payload_json FROM session_events WHERE session_id = ? AND type = 'NOTICE'",
                    String.class, sessionId).stream().filter(text -> text.contains("member-removed")).findFirst()
                    .orElse("");
            assertThat(removedNotice).contains("member-removed");
            assertThat(get("/api/v1/sessions/" + sessionId, m2.token).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/runs/" + m2BlockedRun, m2.token).statusCode()).isEqualTo(404);
            blockLatch.countDown();
            blockContent = null;
            assertThat(awaitRun(admin, m1QueuedRun)).isEqualTo("COMPLETED");
            assertThat(JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=session.member.remove", admin)
                    .body()).path("items").toString()).contains("session.member.remove")
                    .contains("userId\\\":" + m2.id);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
            deleteMember(admin, m3.id);
            deleteMember(admin, outsider.id);
        }
    }

    @Test
    @DisplayName("所有者转移与成员主动退出：权限、角色变化、通知/审计与 SSE 帧")
    void ownerTransferAndMemberLeave() throws Exception {
        String admin = login("admin", "plugento-dev");
        long adminId = JSON.readTree(get("/api/v1/auth/me", admin).body()).path("id").asLong();
        Member m1 = createMember(admin, "转让甲");
        Member m2 = createMember(admin, "转让乙");
        Member outsider = createMember(admin, "转让外人");
        long agentId = createAgent(admin, List.of());
        long sessionId = createSession(admin, agentId);
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "EDITOR"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);

            // 非 Owner 不能转移：成员 403，非成员 404；目标是当前所有者 400；目标非成员 404；缺 userId 400
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", m2.id), m1.token).statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", m1.id), outsider.token).statusCode()).isEqualTo(404);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", adminId), admin).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", outsider.id), admin).statusCode()).isEqualTo(404);
            assertThat(sendJson("/api/v1/sessions/" + sessionId + "/owner", Map.of(), admin, "POST").statusCode())
                    .isEqualTo(400);

            SseClient m2Sse = new SseClient(m2.token, sessionId, 0);
            m2Sse.awaitFrame(frame -> frame.contains("presence.updated"), 5000);

            // 转移给已有成员 m1
            HttpResponse<String> transferred = postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", m1.id), admin);
            assertThat(transferred.statusCode()).as(transferred.body()).isEqualTo(200);
            JsonNode view = JSON.readTree(transferred.body());
            assertThat(view.path("owner").path("userId").asLong()).isEqualTo(m1.id);
            assertThat(view.path("owner").path("displayName").asText()).isEqualTo(m1.displayName);
            assertThat(view.path("myRole").asText()).isEqualTo("EDITOR");
            boolean adminIsEditor = false;
            for (JsonNode member : view.path("members")) {
                assertThat(member.path("userId").asLong()).isNotEqualTo(m1.id);
                if (member.path("userId").asLong() == adminId) {
                    adminIsEditor = "EDITOR".equals(member.path("role").asText());
                }
            }
            assertThat(adminIsEditor).isTrue();
            assertThat(jdbcTemplate.queryForObject("SELECT user_id FROM sessions WHERE id = ?", Long.class, sessionId))
                    .isEqualTo(m1.id);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM session_members WHERE session_id = ? AND user_id = ?", Integer.class,
                    sessionId, m1.id)).isZero();
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT role FROM session_members WHERE session_id = ? AND user_id = ?", String.class,
                    sessionId, adminId)).isEqualTo("EDITOR");

            // 在线成员收到 session.event 帧（现有 NOTICE 事件 owner-transferred）
            assertThat(m2Sse.awaitFrame(frame -> frame.contains("session.event") && frame.contains("owner-transferred"),
                    5000)).contains("owner-transferred");
            m2Sse.close();

            // 新所有者收到站内通知；写审计
            JsonNode m1Notes = JSON.readTree(get("/api/v1/notifications?page=1&size=10", m1.token).body());
            assertThat(m1Notes.path("items").get(0).path("type").asText()).isEqualTo("session.owner");
            assertThat(m1Notes.path("items").get(0).path("title").asText()).contains("所有者");
            assertThat(m1Notes.path("items").get(0).path("sessionId").asLong()).isEqualTo(sessionId);
            assertThat(JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=session.owner.transfer", admin)
                    .body()).path("items").toString()).contains("session.owner.transfer")
                    .contains("ownerUserId");

            // 原所有者降为 Editor：仍可操作（清空上下文）但不能管理成员或删除会话
            JsonNode adminDetail = JSON.readTree(get("/api/v1/sessions/" + sessionId, admin).body());
            assertThat(adminDetail.path("session").path("role").asText()).isEqualTo("EDITOR");
            assertThat(adminDetail.path("session").path("ownerUserId").asLong()).isEqualTo(m1.id);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/context/reset", Map.of(), admin).statusCode())
                    .isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", outsider.id, "role", "VIEWER"), admin).statusCode()).isEqualTo(403);
            assertThat(delete("/api/v1/sessions/" + sessionId, admin).statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/owner",
                    Map.of("userId", m2.id), admin).statusCode()).isEqualTo(403);

            // 新所有者可管理成员
            assertThat(sendJson("/api/v1/sessions/" + sessionId + "/members/" + m2.id,
                    Map.of("role", "EDITOR"), m1.token, "PATCH").statusCode()).isEqualTo(200);

            // 主动退出：Owner 拒绝（400），非成员 404
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/me", m1.token).statusCode()).isEqualTo(400);
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/me", outsider.token).statusCode())
                    .isEqualTo(404);

            // 成员退出：断流、立即失去访问、写审计
            SseClient m2LeaveSse = new SseClient(m2.token, sessionId, 0);
            m2LeaveSse.awaitFrame(frame -> frame.contains("presence.updated"), 5000);
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/me", m2.token).statusCode()).isEqualTo(204);
            assertThat(m2LeaveSse.awaitEnded(5000)).isTrue();
            m2LeaveSse.close();
            assertThat(get("/api/v1/sessions/" + sessionId, m2.token).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/sessions/" + sessionId + "/members", m2.token).statusCode()).isEqualTo(404);
            assertThat(get("/api/v1/sessions/" + sessionId + "/events/stream?afterId=0", m2.token).statusCode())
                    .isEqualTo(404);
            assertThat(JSON.readTree(get("/api/v1/admin/audit-logs?page=1&size=10&action=session.member.leave", admin)
                    .body()).path("items").toString()).contains("session.member.leave")
                    .contains("userId\\\":" + m2.id);

            // 退出后可被再次分享加入
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "VIEWER"), m1.token).statusCode()).isEqualTo(200);
            HttpResponse<String> rejoined = get("/api/v1/sessions/" + sessionId, m2.token);
            assertThat(rejoined.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(rejoined.body()).path("session").path("role").asText()).isEqualTo("VIEWER");

            // 新所有者可删除会话
            assertThat(delete("/api/v1/sessions/" + sessionId, m1.token).statusCode()).isEqualTo(204);
            assertThat(get("/api/v1/sessions/" + sessionId, admin).statusCode()).isEqualTo(404);
        } finally {
            delete("/api/v1/sessions/" + sessionId, m1.token);
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
            deleteMember(admin, outsider.id);
        }
    }

    @Test
    @DisplayName("确认规则：只有发起人（Participant+）或 Editor+ 能答复工具确认")
    void confirmPermissionRules() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member initiator = createMember(admin, "确认发起人");
        Member peer = createMember(admin, "确认同组成员");
        Member editor = createMember(admin, "确认编辑者");
        Member outsider = createMember(admin, "确认局外人");
        long agentId = createAgent(admin, List.of("collab-confirm-plugin"));
        long sessionId = createSession(admin, agentId);
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", initiator.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", peer.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", editor.id, "role", "EDITOR"), admin).statusCode()).isEqualTo(200);

            callToolName.set(WRITE_TOOL);
            long runId = startRun(initiator.token, sessionId, "执行写操作", List.of());
            awaitStatus(initiator.token, runId, "WAITING_CONFIRMATION");
            long stepId = readConfirmationStepId(initiator.token, runId);

            assertThat(postJson("/api/v1/runs/" + runId + "/confirm",
                    Map.of("stepId", stepId, "approve", true), peer.token).statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/runs/" + runId + "/confirm",
                    Map.of("stepId", stepId, "approve", true), outsider.token).statusCode()).isEqualTo(404);
            assertThat(postJson("/api/v1/runs/" + runId + "/confirm",
                    Map.of("stepId", stepId, "approve", true), initiator.token).statusCode()).isEqualTo(204);
            assertThat(awaitRun(initiator.token, runId)).isEqualTo("COMPLETED");
            assertThat(writeToolInvocations.get()).isEqualTo(1);

            // Editor 可答复他人发起的 Run 确认
            long secondRunId = startRun(initiator.token, sessionId, "再次执行写操作", List.of());
            awaitStatus(initiator.token, secondRunId, "WAITING_CONFIRMATION");
            long secondStepId = readConfirmationStepId(initiator.token, secondRunId);
            assertThat(postJson("/api/v1/runs/" + secondRunId + "/confirm",
                    Map.of("stepId", secondStepId, "approve", true), editor.token).statusCode()).isEqualTo(204);
            assertThat(awaitRun(initiator.token, secondRunId)).isEqualTo("COMPLETED");
            assertThat(writeToolInvocations.get()).isEqualTo(2);
            callToolName.set(null);
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, initiator.id);
            deleteMember(admin, peer.id);
            deleteMember(admin, editor.id);
            deleteMember(admin, outsider.id);
        }
    }

    /** 订阅 Run SSE 回放，读取 confirmation.required 的真实 stepId（TOOL_CALL 事件里的 stepId 与确认 gate 不同源）。 */
    private long readConfirmationStepId(String token, long runId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/api/v1/runs/" + runId + "/events?afterSeq=0"))
                .timeout(Duration.ofSeconds(20))
                .header("Cookie", token)
                .GET()
                .build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String currentEvent = null;
            String currentData = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    if ("confirmation.required".equals(currentEvent) && currentData != null) {
                        return JSON.readTree(currentData).path("stepId").asLong();
                    }
                    currentEvent = null;
                    currentData = null;
                } else if (line.startsWith("event:")) {
                    currentEvent = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    currentData = line.substring(5).trim();
                }
            }
        }
        throw new AssertionError("未收到 confirmation.required：" + runId);
    }

    @Test
    @DisplayName("CHAT_MESSAGE 与未读聊天注入：不建 Run、进 <chat> 块与水位推进、历史带发送人前缀")
    void chatMessagesAndUnreadDigestInjection() throws Exception {
        String admin = login("admin", "plugento-dev");
        String adminName = JSON.readTree(get("/api/v1/auth/me", admin).body()).path("displayName").asText();
        Member m1 = createMember(admin, "群聊甲");
        Member m2 = createMember(admin, "群聊乙");
        Member viewer = createMember(admin, "群聊只读");
        Member outsider = createMember(admin, "群聊外人");
        long agentId = createAgent(admin, List.of());
        long sessionId = createSession(admin, agentId);
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", viewer.id, "role", "VIEWER"), admin).statusCode()).isEqualTo(200);

            // 权限与校验：Viewer 403、非成员 404、空内容与超长 400
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "hi"), viewer.token).statusCode()).isEqualTo(403);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "hi"), outsider.token).statusCode()).isEqualTo(404);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "   "), m1.token).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "x".repeat(4001)), m1.token).statusCode()).isEqualTo(400);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "hi", "mentions", List.of(Map.of("type", "bot", "label", "x"))), m1.token)
                    .statusCode()).isEqualTo(400);

            // 发送人类聊天：写 CHAT_MESSAGE 事件，不建 Run、不写 messages
            Map<String, Object> mentionM2 = Map.of("type", "user", "id", m2.id, "label", m2.displayName);
            HttpResponse<String> chat1 = postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", " 这个数对不上 ", "mentions", List.of(mentionM2)), m1.token);
            assertThat(chat1.statusCode()).as(chat1.body()).isEqualTo(200);
            JsonNode chat1View = JSON.readTree(chat1.body());
            assertThat(chat1View.path("type").asText()).isEqualTo("CHAT_MESSAGE");
            assertThat(chat1View.path("runId").isNull()).isTrue();
            JsonNode chat1Payload = JSON.readTree(chat1View.path("payload").asText());
            assertThat(chat1Payload.path("senderId").asLong()).isEqualTo(m1.id);
            assertThat(chat1Payload.path("senderName").asText()).isEqualTo(m1.displayName);
            assertThat(chat1Payload.path("content").asText()).isEqualTo("这个数对不上");
            assertThat(chat1Payload.path("mentions").get(0).path("type").asText()).isEqualTo("user");
            assertThat(chat1Payload.path("mentions").get(0).path("id").asLong()).isEqualTo(m2.id);
            HttpResponse<String> chat2 = postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "@Agent 帮忙复核北京那笔",
                            "mentions", List.of(Map.of("type", "agent", "label", "Agent"))), m2.token);
            assertThat(chat2.statusCode()).as(chat2.body()).isEqualTo(200);
            long chat2Id = JSON.readTree(chat2.body()).path("id").asLong();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM runs WHERE session_id = ?", Integer.class,
                    sessionId)).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM messages WHERE session_id = ?", Integer.class,
                    sessionId)).isZero();

            // m2 发起 Run：模型本轮输入前拼 <chat> 未读块，用户消息带发送人姓名前缀；messages 保持原文
            callToolName.set(null);
            captured.clear();
            HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "请复核", "mentions", List.of(mentionM2)), m2.token);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).path("id").asLong();
            assertThat(awaitRun(admin, runId)).isEqualTo("COMPLETED");
            String lastUser = lastUserContent(captured.poll());
            assertThat(lastUser).contains("<chat>").contains("</chat>");
            assertThat(lastUser).contains("- " + m1.displayName + "：这个数对不上");
            assertThat(lastUser).contains("- " + m2.displayName + "：@Agent 帮忙复核北京那笔");
            assertThat(lastUser.indexOf("<chat>")).isLessThan(lastUser.indexOf("请复核"));
            assertThat(lastUser).endsWith(m2.displayName + "：请复核");
            assertThat(jdbcTemplate.queryForObject("SELECT chat_heard_event_id FROM sessions WHERE id = ?", Long.class,
                    sessionId)).isEqualTo(chat2Id);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT content FROM messages WHERE session_id = ? AND role = 'USER'", String.class, sessionId))
                    .isEqualTo("请复核");
            String userEventPayload = jdbcTemplate.queryForObject(
                    "SELECT payload_json FROM session_events WHERE run_id = ? AND type = 'USER_MESSAGE'", String.class,
                    runId);
            assertThat(userEventPayload).contains("\"senderId\":" + m2.id).contains("\"type\":\"user\"");

            // 下一轮：旧聊天不重复注入，历史用户消息带姓名前缀（无 <chat>），本轮也带发送人前缀
            captured.clear();
            long secondRun = startAndAwait(m1.token, sessionId, "再看一下");
            ModelRequest secondRequest = captured.poll();
            String secondLastUser = lastUserContent(secondRequest);
            assertThat(secondLastUser).doesNotContain("<chat>");
            assertThat(secondLastUser).endsWith(m1.displayName + "：再看一下");
            List<String> historyUsers = secondRequest.messages().stream()
                    .filter(message -> "user".equals(message.role()))
                    .map(ChatMessage::content)
                    .toList();
            assertThat(historyUsers).contains(m2.displayName + "：请复核");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT payload_json FROM session_events WHERE run_id = ? AND type = 'USER_MESSAGE'", String.class,
                    secondRun)).contains("\"senderId\":" + m1.id);

            // 新聊天只注入给下一轮
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "补充一条"), m2.token).statusCode()).isEqualTo(200);
            captured.clear();
            startAndAwait(admin, sessionId, "汇总");
            String thirdLastUser = lastUserContent(captured.poll());
            assertThat(thirdLastUser).contains("补充一条").doesNotContain("这个数对不上");
            assertThat(thirdLastUser).endsWith(adminName + "：汇总");
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
            deleteMember(admin, viewer.id);
            deleteMember(admin, outsider.id);
        }
    }

    @Test
    @DisplayName("会话分支：成员继承与传播、隔离、分支配额、产物合并/冲突、cherry-pick 与权限（ADR-0054/0055）")
    void sessionBranchesCreateAndMerge() throws Exception {
        String admin = login("admin", "plugento-dev");
        Member owner = createMember(admin, "主线主");
        Member editor = createMember(admin, "分支编辑");
        Member outsider = createMember(admin, "分支外人");
        long agentId = createAgent(admin, List.of());
        long mainId = createSession(owner.token, agentId);
        long branchId = -1;
        try {
            assertThat(startAndAwait(owner.token, mainId, "主线第一轮")).isPositive();
            JsonNode mainDetail = JSON.readTree(get("/api/v1/sessions/" + mainId, owner.token).body());
            assertThat(mainDetail.path("session").path("parentSessionId").isNull()).isTrue();
            long firstEventId = mainDetail.path("events").get(0).path("id").asLong();
            assertThat(postJson("/api/v1/sessions/" + mainId + "/members",
                    Map.of("userId", editor.id, "role", "EDITOR"), owner.token).statusCode()).isEqualTo(200);

            HttpResponse<String> forked = postJson("/api/v1/sessions/" + mainId + "/fork",
                    Map.of("throughEventId", firstEventId), editor.token);
            assertThat(forked.statusCode()).as(forked.body()).isEqualTo(200);
            JsonNode branchView = JSON.readTree(forked.body());
            branchId = branchView.path("id").asLong();
            assertThat(branchView.path("parentSessionId").asLong()).isEqualTo(mainId);
            assertThat(branchView.path("baseEventId").asLong()).isEqualTo(firstEventId);
            assertThat(branchView.path("branchStatus").asText()).isEqualTo("ACTIVE");
            assertThat(branchView.path("title").asText()).endsWith(" · 分支");
            assertThat(branchView.path("ownerUserId").asLong()).isEqualTo(editor.id);
            assertThat(branchView.path("memberCount").asInt()).isEqualTo(2);
            // 成员继承与跨用户自动可见：主线 Owner 自动成为分支 Editor，可在列表中看到并访问分支
            JsonNode ownerList = JSON.readTree(get("/api/v1/sessions?page=1&size=100", owner.token).body());
            assertThat(ownerList.path("items").toString()).contains("\"id\":" + branchId).contains("\"role\":\"EDITOR\"");
            assertThat(get("/api/v1/sessions/" + branchId, owner.token).statusCode()).isEqualTo(200);
            JsonNode branchMembers = JSON.readTree(get("/api/v1/sessions/" + branchId + "/members", editor.token).body());
            assertThat(branchMembers.path("members").toString()).contains("\"userId\":" + owner.id)
                    .contains("\"role\":\"EDITOR\"");
            JsonNode editorList = JSON.readTree(get("/api/v1/sessions?page=1&size=100", editor.token).body());
            assertThat(editorList.path("items").toString()).contains("\"parentSessionId\":" + mainId)
                    .contains("\"branchStatus\":\"ACTIVE\"");

            // 父会话成员变更传播到分支：加入后可见，移除后不可见
            assertThat(postJson("/api/v1/sessions/" + mainId + "/members",
                    Map.of("userId", outsider.id, "role", "VIEWER"), owner.token).statusCode()).isEqualTo(200);
            assertThat(get("/api/v1/sessions/" + branchId + "/members", editor.token).body()).contains("\"userId\":"
                    + outsider.id).contains("\"role\":\"VIEWER\"");
            assertThat(delete("/api/v1/sessions/" + mainId + "/members/" + outsider.id, owner.token).statusCode())
                    .isEqualTo(204);
            assertThat(get("/api/v1/sessions/" + branchId + "/members", editor.token).body())
                    .doesNotContain("\"userId\":" + outsider.id);
            assertThat(get("/api/v1/sessions/" + branchId, outsider.token).statusCode()).isEqualTo(404);

            // 分支内 Run 不影响主线事件与消息
            long mainEventsBefore = mainDetail.path("events").size();
            assertThat(startAndAwait(editor.token, branchId, "分支内工作")).isPositive();
            JsonNode branchDetail = JSON.readTree(get("/api/v1/sessions/" + branchId, editor.token).body());
            assertThat(branchDetail.path("messages").toString()).contains("分支内工作").contains("回答：");
            JsonNode mainAfter = JSON.readTree(get("/api/v1/sessions/" + mainId, owner.token).body());
            assertThat(mainAfter.path("events").size()).isEqualTo(mainEventsBefore);
            assertThat(mainAfter.path("messages").toString()).doesNotContain("分支内工作");

            // 分支独立配额：设置极小配额后分支 Run 返回 429，清空后恢复
            HttpResponse<String> quotaSet = sendJson("/api/v1/sessions/" + branchId + "/branch",
                    Map.of("tokenLimitM", 0.000001), editor.token, "PATCH");
            assertThat(quotaSet.statusCode()).as(quotaSet.body()).isEqualTo(200);
            assertThat(JSON.readTree(quotaSet.body()).path("branchTokenLimitM").asDouble()).isEqualTo(0.000001);
            HttpResponse<String> quotaRun = postJson("/api/v1/sessions/" + branchId + "/runs",
                    Map.of("content", "超配额"), editor.token);
            assertThat(quotaRun.statusCode()).as(quotaRun.body()).isEqualTo(429);
            assertThat(quotaRun.body()).contains("分支");
            Map<String, Object> clearQuota = new java.util.HashMap<>();
            clearQuota.put("tokenLimitM", null);
            HttpResponse<String> quotaClear = sendJson("/api/v1/sessions/" + branchId + "/branch", clearQuota,
                    editor.token, "PATCH");
            assertThat(quotaClear.statusCode()).as(quotaClear.body()).isEqualTo(200);
            assertThat(JSON.readTree(quotaClear.body()).path("branchTokenLimitM").isNull()).isTrue();

            // 构造分支产物与主线同名冲突产物（实体文件写入 artifacts 目录；storage_key 全局唯一，带本次运行后缀）
            Long workspaceId = jdbcTemplate.queryForObject("SELECT workspace_id FROM sessions WHERE id = ?",
                    Long.class, mainId);
            String suffix = String.valueOf(System.nanoTime());
            java.nio.file.Path artifactsRoot = artifactCollector.artifactsRoot();
            java.nio.file.Path branchSrc = artifactsRoot.resolve("branch-src-" + suffix);
            java.nio.file.Files.createDirectories(branchSrc);
            java.nio.file.Files.writeString(branchSrc.resolve("report.txt"), "branch-report");
            java.nio.file.Files.writeString(branchSrc.resolve("notes.txt"), "branch-notes");
            String parentKey = "parent-src-" + suffix + "/report.txt";
            String branchReportKey = "branch-src-" + suffix + "/report.txt";
            String branchNotesKey = "branch-src-" + suffix + "/notes.txt";
            String parentSha = "a".repeat(64);
            String branchReportSha = "b".repeat(64);
            String branchNotesSha = "c".repeat(64);
            jdbcTemplate.update("INSERT INTO files (workspace_id, session_id, run_id, kind, name, mime_type, size, "
                    + "sha256, storage_key, created_at) VALUES (?, ?, NULL, 'ARTIFACT', 'report.txt', 'text/plain', "
                    + "1, ?, ?, NOW(3))", workspaceId, mainId, parentSha, parentKey);
            jdbcTemplate.update("INSERT INTO files (workspace_id, session_id, run_id, kind, name, mime_type, size, "
                    + "sha256, storage_key, created_at) VALUES (?, ?, NULL, 'ARTIFACT', 'report.txt', 'text/plain', "
                    + "14, ?, ?, NOW(3))", workspaceId, branchId, branchReportSha, branchReportKey);
            jdbcTemplate.update("INSERT INTO files (workspace_id, session_id, run_id, kind, name, mime_type, size, "
                    + "sha256, storage_key, created_at) VALUES (?, ?, NULL, 'ARTIFACT', 'notes.txt', 'text/plain', "
                    + "12, ?, ?, NOW(3))", workspaceId, branchId, branchNotesSha, branchNotesKey);

            // cherry-pick 最近一轮用户/助手消息 + RENAME 处理同名产物冲突
            long userIdEvent = -1;
            long assistantEvent = -1;
            for (JsonNode event : branchDetail.path("events")) {
                if ("USER_MESSAGE".equals(event.path("type").asText())) {
                    userIdEvent = event.path("id").asLong();
                } else if ("ASSISTANT_MESSAGE".equals(event.path("type").asText())) {
                    assistantEvent = event.path("id").asLong();
                }
            }
            assertThat(userIdEvent).isPositive();
            assertThat(assistantEvent).isPositive();
            assertThat(postJson("/api/v1/sessions/" + branchId + "/merge", Map.of(), outsider.token).statusCode())
                    .isEqualTo(404);
            assertThat(postJson("/api/v1/sessions/" + mainId + "/merge", Map.of(), owner.token).statusCode())
                    .isEqualTo(400);
            Map<String, Object> mergeBody = new java.util.HashMap<>();
            mergeBody.put("cherryPickEventIds", List.of(userIdEvent, assistantEvent));
            mergeBody.put("artifactConflictPolicy", "RENAME");
            HttpResponse<String> merged = postJson("/api/v1/sessions/" + branchId + "/merge", mergeBody, editor.token);
            assertThat(merged.statusCode()).as(merged.body()).isEqualTo(200);
            JsonNode mergeResult = JSON.readTree(merged.body());
            assertThat(mergeResult.path("branch").path("branchStatus").asText()).isEqualTo("MERGED");
            assertThat(mergeResult.path("cherryPickedEvents").asInt()).isEqualTo(2);
            assertThat(mergeResult.path("mergedArtifacts").toString()).contains("notes.txt");
            assertThat(mergeResult.path("renamedArtifacts").size()).isEqualTo(1);
            assertThat(mergeResult.path("renamedArtifacts").get(0).asText()).contains("(分支" + branchId + ")");
            assertThat(mergeResult.path("conflicts").toString()).contains("report.txt");
            assertThat(jdbcTemplate.queryForObject("SELECT branch_status FROM sessions WHERE id = ?",
                    String.class, branchId)).isEqualTo("MERGED");

            JsonNode mainMerged = JSON.readTree(get("/api/v1/sessions/" + mainId, owner.token).body());
            assertThat(mainMerged.path("messages").toString()).contains("分支内工作");
            JsonNode lastEvent = mainMerged.path("events").get(mainMerged.path("events").size() - 1);
            assertThat(lastEvent.path("type").asText()).isEqualTo("NOTICE");
            JsonNode payload = JSON.readTree(lastEvent.path("payload").asText());
            assertThat(payload.path("kind").asText()).isEqualTo("branch-merged");
            assertThat(payload.path("branchSessionId").asLong()).isEqualTo(branchId);
            assertThat(payload.path("summary").asText()).contains("分支内工作");
            assertThat(payload.path("cherryPickedEvents").asInt()).isEqualTo(2);
            assertThat(payload.path("message").asText()).contains("已采纳分支").contains("分支内工作");
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM files WHERE session_id = ? AND kind = 'ARTIFACT'", Integer.class, mainId))
                    .isEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT sha256 FROM files WHERE session_id = ? AND name = 'report.txt'", String.class, mainId))
                    .isEqualTo(parentSha);
            assertThat(postJson("/api/v1/sessions/" + branchId + "/merge", Map.of(), editor.token).statusCode())
                    .isEqualTo(400);
        } finally {
            jdbcTemplate.update("DELETE FROM files WHERE session_id IN (?, ?)", mainId, branchId > 0 ? branchId : mainId);
            if (branchId > 0) {
                delete("/api/v1/sessions/" + branchId, editor.token);
            }
            delete("/api/v1/sessions/" + mainId, owner.token);
            delete("/api/v1/agent-profiles/" + agentId, admin);
        }
    }

    @Test
    @DisplayName("会话 SSE 与在场：回放/实时、watermark 重置/回退/分叉、移除成员与删除会话断流")
    void sessionSsePresenceAndWatermarks() throws Exception {
        String admin = login("admin", "plugento-dev");
        String adminName = JSON.readTree(get("/api/v1/auth/me", admin).body()).path("displayName").asText();
        Member m1 = createMember(admin, "在场甲");
        Member m2 = createMember(admin, "在场乙");
        Member outsider = createMember(admin, "在场外人");
        long agentId = createAgent(admin, List.of());
        long sessionId = createSession(admin, agentId);
        try {
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m1.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "VIEWER"), admin).statusCode()).isEqualTo(200);
            // 非成员连会话 SSE 404
            assertThat(get("/api/v1/sessions/" + sessionId + "/events/stream?afterId=0", outsider.token).statusCode())
                    .isEqualTo(404);

            // m1 连接：连接即在场
            SseClient c1 = new SseClient(m1.token, sessionId, 0);
            String presence1 = c1.awaitFrame(frame -> frame.contains("presence.updated"), 5000);
            assertThat(presence1).contains("\"count\":1").contains(m1.displayName);

            // 新聊天广播为 session.event（带 event id）
            HttpResponse<String> chat = postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "第一条聊天"), admin);
            long chat1Id = JSON.readTree(chat.body()).path("id").asLong();
            String eventFrame = c1.awaitFrame(frame -> frame.contains("session.event") && frame.contains("CHAT_MESSAGE"),
                    5000);
            assertThat(eventFrame).contains("id:" + chat1Id).contains("第一条聊天");

            // 会话详情带 presence
            JsonNode detail = JSON.readTree(get("/api/v1/sessions/" + sessionId, admin).body());
            assertThat(detail.path("presence").path("count").asInt()).isEqualTo(1);
            assertThat(detail.path("presence").path("names").toString()).contains(m1.displayName);

            // m2 后连：回放既有事件 + 实时在场广播
            SseClient c2 = new SseClient(m2.token, sessionId, 0);
            String replay = c2.awaitFrame(frame -> frame.contains("session.event") && frame.contains("CHAT_MESSAGE"),
                    5000);
            assertThat(replay).contains("第一条聊天");
            assertThat(c1.awaitFrame(frame -> frame.contains("presence.updated") && frame.contains("\"count\":2"), 5000))
                    .contains(m1.displayName).contains(m2.displayName);
            assertThat(c2.awaitFrame(frame -> frame.contains("presence.updated") && frame.contains("\"count\":2"), 5000))
                    .isNotBlank();
            // 断开即离开在场：客户端断开后服务端在下一次写入时感知；首次写入可能仍成功，多触发几次广播
            c2.close();
            long chatExtraId = chat1Id;
            boolean leftPresence = false;
            for (int i = 0; i < 4 && !leftPresence; i++) {
                chatExtraId = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                        Map.of("content", "断线检测" + i), admin).body()).path("id").asLong();
                try {
                    c1.awaitFrame(frame -> frame.contains("presence.updated") && frame.contains("\"count\":1"), 1500);
                    leftPresence = true;
                } catch (AssertionError ignored) {
                    // 连接关闭尚未被服务端感知，继续触发广播
                }
            }
            assertThat(leftPresence).as("客户端断开后应在场人数回落为 1").isTrue();

            // 水位：Run 进入执行后推进到未读聊天最大 id
            long runId = startAndAwait(admin, sessionId, "第一问");
            assertThat(runId).isPositive();
            assertThat(jdbcTemplate.queryForObject("SELECT chat_heard_event_id FROM sessions WHERE id = ?", Long.class,
                    sessionId)).isEqualTo(chatExtraId);
            // 新增一条未听聊天后回退到已听聊天事件：剩余最大聊天 id = chatExtra，旧水位 = chatExtra，均保持
            long chat2Id = JSON.readTree(postJson("/api/v1/sessions/" + sessionId + "/chat-messages",
                    Map.of("content", "回退前的聊天"), m1.token).body()).path("id").asLong();
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/rewind", Map.of("eventId", chatExtraId), admin)
                    .statusCode()).isEqualTo(200);
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM session_events WHERE id = ?", Integer.class,
                    chat2Id)).isZero();
            assertThat(jdbcTemplate.queryForObject("SELECT chat_heard_event_id FROM sessions WHERE id = ?", Long.class,
                    sessionId)).isEqualTo(chatExtraId);
            // reset：水位推进到当前最大事件 id（CONTEXT_BOUNDARY）
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/context/reset", Map.of(), admin).statusCode())
                    .isEqualTo(200);
            long maxEventId = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(id), 0) FROM session_events WHERE session_id = ?", Long.class, sessionId);
            assertThat(jdbcTemplate.queryForObject("SELECT chat_heard_event_id FROM sessions WHERE id = ?", Long.class,
                    sessionId)).isEqualTo(maxEventId);

            // fork：复制 CHAT_MESSAGE 作为展示历史，但副本水位取复制后最大聊天 id（视为已读，不重播）
            HttpResponse<String> forked = postJson("/api/v1/sessions/" + sessionId + "/fork", Map.of(), admin);
            assertThat(forked.statusCode()).as(forked.body()).isEqualTo(200);
            long forkId = JSON.readTree(forked.body()).path("id").asLong();
            Long forkMaxChat = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(MAX(id), 0) FROM session_events WHERE session_id = ? AND type = 'CHAT_MESSAGE'",
                    Long.class, forkId);
            assertThat(forkMaxChat).isPositive();
            assertThat(jdbcTemplate.queryForObject("SELECT chat_heard_event_id FROM sessions WHERE id = ?", Long.class,
                    forkId)).isEqualTo(forkMaxChat);
            captured.clear();
            startAndAwait(admin, forkId, "副本首轮");
            assertThat(lastUserContent(captured.poll())).doesNotContain("<chat>");

            // 移除成员：服务端关闭其会话 SSE 连接，后续 404
            assertThat(postJson("/api/v1/sessions/" + sessionId + "/members",
                    Map.of("userId", m2.id, "role", "PARTICIPANT"), admin).statusCode()).isEqualTo(200);
            SseClient cM2 = new SseClient(m2.token, sessionId, maxEventId);
            cM2.awaitFrame(frame -> frame.contains("presence.updated"), 5000);
            assertThat(delete("/api/v1/sessions/" + sessionId + "/members/" + m2.id, admin).statusCode()).isEqualTo(204);
            assertThat(cM2.awaitEnded(5000)).isTrue();
            cM2.close();
            assertThat(get("/api/v1/sessions/" + sessionId, m2.token).statusCode()).isEqualTo(404);

            // 删除会话：服务端关闭剩余订阅者连接
            SseClient cAdmin = new SseClient(admin, sessionId, maxEventId);
            String adminPresence = cAdmin.awaitFrame(frame -> frame.contains("presence.updated"), 5000);
            assertThat(adminPresence).contains("\"count\":").contains(adminName);
            assertThat(delete("/api/v1/sessions/" + sessionId, admin).statusCode()).isEqualTo(204);
            assertThat(cAdmin.awaitEnded(5000)).isTrue();
            cAdmin.close();
            c1.close();
        } finally {
            delete("/api/v1/sessions/" + sessionId, admin);
            delete("/api/v1/agent-profiles/" + agentId, admin);
            deleteMember(admin, m1.id);
            deleteMember(admin, m2.id);
            deleteMember(admin, outsider.id);
        }
    }

    /** 测试用最小 SSE 客户端：后台虚拟线程持续解析事件块入队（跳过以 ":" 开头的注释行）。 */
    private final class SseClient {
        private final InputStream stream;
        private final BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        private volatile boolean ended;

        SseClient(String token, long sessionId, long afterId) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(
                            uri("/api/v1/sessions/" + sessionId + "/events/stream?afterId=" + afterId))
                    .timeout(Duration.ofSeconds(20))
                    .header("Cookie", token)
                    .GET()
                    .build();
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).as("SSE 连接状态").isEqualTo(200);
            this.stream = response.body();
            Thread.ofVirtual().name("sse-test-reader").start(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder block = new StringBuilder();
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            if (block.length() > 0) {
                                frames.offer(block.toString());
                                block.setLength(0);
                            }
                        } else if (!line.startsWith(":")) {
                            block.append(line).append('\n');
                        }
                    }
                } catch (IOException ignored) {
                    // 连接关闭
                }
                ended = true;
            });
        }

        String awaitFrame(Predicate<String> predicate, long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                String frame = frames.poll(50, TimeUnit.MILLISECONDS);
                if (frame != null && predicate.test(frame)) {
                    return frame;
                }
            }
            throw new AssertionError("超时未收到匹配的 SSE 帧");
        }

        boolean awaitEnded(long timeoutMs) throws InterruptedException {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                if (ended) {
                    return true;
                }
                Thread.sleep(50);
            }
            return ended;
        }

        void close() {
            try {
                stream.close();
            } catch (IOException ignored) {
                // 已关闭
            }
        }
    }

    private record Member(long id, String token, String displayName) {}

    private Member createMember(String admin, String prefix) throws Exception {
        String username = "collab_" + System.nanoTime();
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

    private long startRun(String token, long sessionId, String content, List<Long> attachmentIds) throws Exception {
        HttpResponse<String> started = postJson("/api/v1/sessions/" + sessionId + "/runs",
                Map.of("content", content, "attachmentIds", attachmentIds), token);
        assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
        return JSON.readTree(started.body()).path("id").asLong();
    }

    private long startAndAwait(String token, long sessionId, String content) throws Exception {
        long runId = startRun(token, sessionId, content, List.of());
        assertThat(awaitRun(token, runId)).isEqualTo("COMPLETED");
        return runId;
    }

    private void awaitStatus(String token, long runId, String... statuses) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        String status = "";
        while (System.currentTimeMillis() < deadline) {
            status = JSON.readTree(get("/api/v1/runs/" + runId, token).body()).path("status").asText();
            for (String wanted : statuses) {
                if (wanted.equals(status)) {
                    return;
                }
            }
            if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
                break;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("Run " + runId + " 状态为 " + status + "，未到达 " + List.of(statuses));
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

    private long createAgent(String access, List<String> pluginKeys) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/agent-profiles", Map.of(
                "name", "协作测试 Agent " + System.nanoTime(),
                "category", "测试",
                "icon", "🤝",
                "systemPrompt", "你是协作测试 Agent",
                "skillKeys", List.of(),
                "pluginKeys", pluginKeys), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private long createSession(String access, long agentId) throws Exception {
        HttpResponse<String> created = postJson("/api/v1/sessions",
                Map.of("title", "共享测试会话 " + System.nanoTime(), "agentProfileId", agentId), access);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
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
