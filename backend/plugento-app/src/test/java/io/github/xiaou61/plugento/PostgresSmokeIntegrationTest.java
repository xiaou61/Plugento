package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.channel.im.persistence.ImInboundMapper;
import io.github.xiaou61.plugento.channel.wecom.persistence.ChannelInboundMapper;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentSessionMapper;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentSessionRow;
import io.github.xiaou61.plugento.kernel.api.model.ModelChunk;
import io.github.xiaou61.plugento.kernel.api.model.ModelEndpoint;
import io.github.xiaou61.plugento.kernel.api.model.ModelProvider;
import io.github.xiaou61.plugento.kernel.api.model.ModelRequest;
import io.github.xiaou61.plugento.kernel.api.slot.SlotType;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryMapper;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionRuntimeSettingMapper;
import io.github.xiaou61.plugento.kernel.persistence.MessageMapper;
import io.github.xiaou61.plugento.kernel.persistence.MessageRow;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.WorkspaceSettingMapper;
import io.github.xiaou61.plugento.kernel.slot.SlotRegistry;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogRow;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryMapper;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryRow;
import io.github.xiaou61.plugento.org.persistence.OrgUnitMapper;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * PostgreSQL 方言集成冒烟（ADR-0087）：仅当 PLUGENTO_TEST_DIALECT=postgres 时运行（CI 的 backend-postgres job），
 * MySQL job 默认跳过。覆盖 Flyway 建全部表、管理员登录、Agent/会话/Run/反馈、知识库上传与中文检索、
 * 定时任务 CRUD、异步 Trace 落库以及全部方言分叉的 Mapper / Writer。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "plugento.knowledge.enabled=true",
        "plugento.knowledge.dir=${java.io.tmpdir}/plugento-pg-test/knowledge",
        "plugento.external-agents.enabled=true",
        "plugento.external-agents.workspace-dir=${java.io.tmpdir}/plugento-pg-test/external-workspaces"
})
@ActiveProfiles("test")
@EnabledIfEnvironmentVariable(named = "PLUGENTO_TEST_DIALECT", matches = "postgres")
class PostgresSmokeIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    SlotRegistry slotRegistry;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    SqlSessionFactory sqlSessionFactory;

    @Autowired
    javax.sql.DataSource dataSource;

    @Autowired
    AclEntryMapper aclEntryMapper;

    @Autowired
    AgentTokenQuotaMapper agentTokenQuotaMapper;

    @Autowired
    ExtensionConfigMapper extensionConfigMapper;

    @Autowired
    ExtensionRuntimeSettingMapper extensionRuntimeSettingMapper;

    @Autowired
    WorkspaceSettingMapper workspaceSettingMapper;

    @Autowired
    ExternalAgentSessionMapper externalAgentSessionMapper;

    @Autowired
    ImInboundMapper imInboundMapper;

    @Autowired
    ChannelInboundMapper channelInboundMapper;

    @Autowired
    OrgUnitMapper orgUnitMapper;

    @Autowired
    ScheduledTaskMapper scheduledTaskMapper;

    @Autowired
    SessionSummaryMapper sessionSummaryMapper;

    @Autowired
    MessageMapper messageMapper;

    @Autowired
    KnowledgeRetrievalLogMapper knowledgeRetrievalLogMapper;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @BeforeEach
    void stubModelProvider() {
        slotRegistry.register(SlotType.MODEL_PROVIDER, "test-pg-smoke-stub", ModelProvider.class,
                new ModelProvider() {
                    @Override
                    public void stream(ModelRequest request, ModelEndpoint endpoint, Consumer<ModelChunk> onChunk) {
                        onChunk.accept(new ModelChunk("PostgreSQL ", List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("冒烟回复", List.of(), false, null, null));
                        onChunk.accept(new ModelChunk("", List.of(), true, 7, 5));
                    }
                });
    }

    @Test
    @DisplayName("PostgreSQL：方言、MyBatis databaseId 与 Flyway 全量建表就绪")
    void dialectAndSchemaReady() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getDatabaseProductName()).containsIgnoringCase("PostgreSQL");
        }
        assertThat(sqlSessionFactory.getConfiguration().getDatabaseId()).isEqualTo("postgres");
        Integer tables = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = current_schema() "
                        + "AND table_type = 'BASE TABLE'", Integer.class);
        assertThat(tables).as("PG schema 表数（含 flyway_schema_history）").isGreaterThanOrEqualTo(80);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE success = FALSE", Integer.class)).isZero();
        for (String table : List.of("users", "sessions", "runs", "knowledge_chunks", "trace_spans",
                "trace_runs", "scheduled_tasks", "push_deliveries", "knowledge_wiki_pages", "workflow_definition_versions")) {
            Integer exists = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = current_schema() "
                            + "AND table_name = ?", Integer.class, table);
            assertThat(exists).as("表 %s 应存在", table).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("PostgreSQL：管理员登录 → 建 Agent/会话 → 发消息 Run（SSE）→ 反馈 upsert → Trace 落库")
    void loginAgentSessionRunFeedbackAndTraceFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        HttpResponse<String> me = send("GET", "/api/v1/auth/me", null, admin);
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(me.body()).get("username").asText()).isEqualTo("admin");

        String agentName = "PG 冒烟 Agent " + System.nanoTime();
        HttpResponse<String> agentCreated = send("POST", "/api/v1/agent-profiles", Map.of(
                "name", agentName,
                "systemPrompt", "你是 PostgreSQL 冒烟测试 Agent", "icon", "🐘", "category", "研发"), admin);
        assertThat(agentCreated.statusCode()).as(agentCreated.body()).isEqualTo(200);
        long agentId = JSON.readTree(agentCreated.body()).get("id").asLong();
        long sessionId = -1;
        try {
            HttpResponse<String> created = send("POST", "/api/v1/sessions",
                    Map.of("title", "PG 冒烟会话 " + System.nanoTime(), "agentProfileId", agentId), admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            sessionId = JSON.readTree(created.body()).get("id").asLong();

            HttpResponse<String> started = send("POST", "/api/v1/sessions/" + sessionId + "/runs",
                    Map.of("content", "你好 PostgreSQL"), admin);
            assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
            long runId = JSON.readTree(started.body()).get("id").asLong();

            HttpResponse<String> sse = send("GET", "/api/v1/runs/" + runId + "/events?afterSeq=0", null, admin);
            assertThat(sse.statusCode()).isEqualTo(200);
            assertThat(sse.body()).contains("event:run.finished").contains("COMPLETED").contains("冒烟回复");

            HttpResponse<String> runResp = send("GET", "/api/v1/runs/" + runId, null, admin);
            assertThat(runResp.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(runResp.body()).get("status").asText()).isEqualTo("COMPLETED");

            // RunFeedbackMapper upsert（ON CONFLICT DO UPDATE）与读回
            assertThat(send("PUT", "/api/v1/runs/" + runId + "/feedback", Map.of("rating", "UP"), admin)
                    .statusCode()).isEqualTo(200);
            HttpResponse<String> down = send("PUT", "/api/v1/runs/" + runId + "/feedback",
                    Map.of("rating", "DOWN"), admin);
            assertThat(down.statusCode()).as(down.body()).isEqualTo(200);
            assertThat(JSON.readTree(down.body()).path("rating").asText()).isEqualTo("DOWN");
            assertThat(JSON.readTree(send("GET", "/api/v1/runs/" + runId + "/feedback", null, admin).body())
                    .path("rating").asText()).isEqualTo("DOWN");

            // 异步 Trace：TraceStoreWriter 的 PG INSERT ... ON CONFLICT / UPSERT 分支
            String traceStatus = TraceTestSupport.awaitQuery(jdbcTemplate,
                    "SELECT status FROM trace_runs WHERE run_id = ? AND status = 'COMPLETED' LIMIT 1", runId);
            assertThat(traceStatus).isEqualTo("COMPLETED");
            assertThat(TraceTestSupport.awaitCount(jdbcTemplate,
                    "SELECT COUNT(*) FROM trace_spans WHERE run_id = ?", 1, runId)).isGreaterThanOrEqualTo(1);
            assertThat(TraceTestSupport.awaitCount(jdbcTemplate,
                    "SELECT COUNT(*) FROM trace_events WHERE run_id = ? AND type IN ('run.started','run.finished')",
                    2, runId)).isEqualTo(2);

            // 平台设置写入 JSON 列 + upsert（WorkspaceSettingMapper ON CONFLICT DO UPDATE）
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("knowledge.topK", 6)), admin).statusCode()).isEqualTo(200);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("knowledge.topK", 7)), admin).statusCode()).isEqualTo(200);
            assertThat(send("POST", "/api/v1/admin/settings/reset",
                    Map.of("keys", List.of("knowledge.topK")), admin).statusCode()).isEqualTo(200);
        } finally {
            if (sessionId > 0) {
                send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
            }
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    @Test
    @DisplayName("PostgreSQL：知识库创建、中文文档上传分块与关键词检索（ILIKE/POSITION 降级检索）")
    void knowledgeUploadAndSearchFlow() throws Exception {
        cleanupKnowledge();
        String admin = login("admin", "plugento-dev");
        String kbKey = "pg-smoke-kb";
        HttpResponse<String> kb = send("POST", "/api/v1/admin/knowledge-bases", Map.of(
                "key", kbKey, "name", "PG 冒烟知识库", "description", "PostgreSQL 冒烟检索"), admin);
        assertThat(kb.statusCode()).as(kb.body()).isEqualTo(200);
        try {
            byte[] markdown = ("# 对账口径说明\n\n"
                    + "A002 金额差异超过 50 元需采购确认。\n\n"
                    + "## 缺失处理\n\nA004 右表缺失需供应商补开发票。\n").getBytes(StandardCharsets.UTF_8);
            HttpResponse<String> uploaded = upload(admin, kbKey, "pg-对账口径说明.md", markdown);
            assertThat(uploaded.statusCode()).as(uploaded.body()).isEqualTo(200);
            long docId = JSON.readTree(uploaded.body()).get("id").asLong();
            await(() -> "READY_LEXICAL".equals(jdbcTemplate.queryForObject(
                    "SELECT status FROM knowledge_documents WHERE id = ?", String.class, docId)), 15_000);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT chunk_count FROM knowledge_documents WHERE id = ?", Integer.class, docId)).isPositive();

            HttpResponse<String> search = send("POST",
                    "/api/v1/admin/knowledge-bases/" + kbKey + "/search",
                    Map.of("query", "对账口径", "topK", 3), admin);
            assertThat(search.statusCode()).as(search.body()).isEqualTo(200);
            assertThat(search.body()).contains("pg-对账口径说明.md").contains("对账口径");

            // listGaps：JSON_OVERLAPS 的 PostgreSQL @> 分支
            HttpResponse<String> gaps = send("GET", "/api/v1/admin/knowledge-bases/" + kbKey + "/gaps?days=7",
                    null, admin);
            assertThat(gaps.statusCode()).as(gaps.body()).isEqualTo(200);

            assertThat(send("DELETE", "/api/v1/admin/knowledge-bases/" + kbKey + "/documents/" + docId,
                    null, admin).statusCode()).isIn(200, 204);
        } finally {
            send("DELETE", "/api/v1/admin/knowledge-bases/" + kbKey, null, admin);
            cleanupKnowledge();
        }
    }

    @Test
    @DisplayName("PostgreSQL：定时任务 CRUD（enabled 布尔列、分页、审计）")
    void scheduledTaskCrudFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        HttpResponse<String> session = send("POST", "/api/v1/sessions", Map.of("title", "PG 定时任务会话"), admin);
        assertThat(session.statusCode()).isEqualTo(200);
        long sessionId = JSON.readTree(session.body()).get("id").asLong();
        long taskId = 0;
        try {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("name", "PG 每日对账");
            input.put("sessionId", sessionId);
            input.put("cronExpression", "0 9 * * * *");
            input.put("prompt", "请执行每日对账");
            HttpResponse<String> created = send("POST", "/api/v1/admin/scheduled-tasks", input, admin);
            assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
            taskId = JSON.readTree(created.body()).get("id").asLong();
            assertThat(JSON.readTree(created.body()).get("enabled").asBoolean()).isTrue();

            HttpResponse<String> page = send("GET", "/api/v1/admin/scheduled-tasks?page=1&size=20", null, admin);
            assertThat(page.statusCode()).isEqualTo(200);
            assertThat(page.body()).contains("PG 每日对账");

            HttpResponse<String> patched = send("PATCH", "/api/v1/admin/scheduled-tasks/" + taskId,
                    Map.of("enabled", false), admin);
            assertThat(patched.statusCode()).as(patched.body()).isEqualTo(200);
            assertThat(JSON.readTree(patched.body()).get("enabled").asBoolean()).isFalse();

            assertThat(send("DELETE", "/api/v1/admin/scheduled-tasks/" + taskId, null, admin).statusCode())
                    .isEqualTo(204);
            taskId = 0;
        } finally {
            if (taskId > 0) {
                send("DELETE", "/api/v1/admin/scheduled-tasks/" + taskId, null, admin);
            }
            send("DELETE", "/api/v1/sessions/" + sessionId, null, admin);
        }
    }

    @Test
    @DisplayName("PostgreSQL：所有方言分叉 Mapper（ON CONFLICT / INSERT IGNORE / JSONB / 布尔列）直接回归")
    void dialectForkedMappersWorkOnPostgres() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Timestamp ts = Timestamp.from(now);
        try {
            // AclEntryMapper.upsert
            AclEntryRow acl = new AclEntryRow();
            acl.workspaceId = 1L;
            acl.resourceType = "PG_SMOKE";
            acl.resourceId = 900000005L;
            acl.subjectType = "USER";
            acl.subjectId = "1";
            acl.permission = "USE";
            acl.effect = "ALLOW";
            acl.createdBy = 1L;
            acl.createdAt = now;
            acl.updatedAt = now;
            aclEntryMapper.upsert(acl);
            acl.effect = "DENY";
            acl.updatedAt = now.plusSeconds(1);
            aclEntryMapper.upsert(acl);
            assertThat(aclEntryMapper.find(1L, "PG_SMOKE", 900000005L, "USER", "1", "USE")
                    .orElseThrow().effect).isEqualTo("DENY");

            // AgentTokenQuotaMapper.upsert
            AgentTokenQuotaRow quota = new AgentTokenQuotaRow();
            quota.workspaceId = 1L;
            quota.agentProfileId = 900000006L;
            quota.scope = "SHARED";
            quota.userId = 0L;
            quota.windowType = "MONTHLY";
            quota.limitM = new BigDecimal("1.500");
            quota.createdAt = now;
            quota.updatedAt = now;
            agentTokenQuotaMapper.upsert(quota);
            quota.limitM = new BigDecimal("2.500");
            quota.updatedAt = now.plusSeconds(1);
            agentTokenQuotaMapper.upsert(quota);
            assertThat(agentTokenQuotaMapper.listByAgent(1L, 900000006L).get(0).limitM)
                    .isEqualByComparingTo("2.500");

            // ExtensionConfigMapper.upsert / upsertGlobal
            ExtensionConfigRow config = new ExtensionConfigRow();
            config.installationId = 900000007L;
            config.configKey = "smoke_key";
            config.valueEnc = "enc-v1";
            config.isSecret = true;
            config.updatedAt = now;
            extensionConfigMapper.upsert(config);
            config.valueEnc = "enc-v2";
            config.updatedAt = now.plusSeconds(1);
            extensionConfigMapper.upsert(config);
            assertThat(extensionConfigMapper.listByInstallation(900000007L).get(0).valueEnc).isEqualTo("enc-v2");
            extensionConfigMapper.upsertGlobal("pg-smoke-ext", "global_key", "g-v1", false, now);
            extensionConfigMapper.upsertGlobal("pg-smoke-ext", "global_key", "g-v2", true, now.plusSeconds(1));
            assertThat(extensionConfigMapper.listByExtensionGlobal("pg-smoke-ext").get(0).valueEnc)
                    .isEqualTo("g-v2");

            // ExtensionRuntimeSettingMapper.upsert
            extensionRuntimeSettingMapper.upsert("pg-smoke-ext", "WORKSPACE", now);
            extensionRuntimeSettingMapper.upsert("pg-smoke-ext", "DEDICATED", now.plusSeconds(1));
            assertThat(extensionRuntimeSettingMapper.findMode("pg-smoke-ext")).isEqualTo("DEDICATED");

            // WorkspaceSettingMapper.upsert（JSON 列按字符串绑定，依赖 URL 的 stringtype=unspecified）
            workspaceSettingMapper.upsert(1L, "pgSmoke.tmp", "{\"a\":1}", now);
            workspaceSettingMapper.upsert(1L, "pgSmoke.tmp", "{\"a\":2}", now.plusSeconds(1));
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT value_json FROM workspace_settings WHERE workspace_id = 1 AND setting_key = ?",
                    String.class, "pgSmoke.tmp")).contains("\"a\"").contains("2");

            // ExternalAgentSessionMapper.upsert
            ExternalAgentSessionRow ext = new ExternalAgentSessionRow();
            ext.sessionId = 900000008L;
            ext.workspaceId = 1L;
            ext.runtimeKey = "rt-1";
            ext.acpSessionId = "acp-1";
            ext.createdAt = now;
            ext.updatedAt = now;
            externalAgentSessionMapper.upsert(ext);
            ext.acpSessionId = "acp-2";
            ext.updatedAt = now.plusSeconds(1);
            externalAgentSessionMapper.upsert(ext);
            assertThat(externalAgentSessionMapper.find(900000008L, 1L).orElseThrow().acpSessionId).isEqualTo("acp-2");

            // INSERT IGNORE → ON CONFLICT DO NOTHING（三处）
            assertThat(imInboundMapper.insertIgnore(900000010L, "pg-smoke-msg", now)).isEqualTo(1);
            assertThat(imInboundMapper.insertIgnore(900000010L, "pg-smoke-msg", now)).isZero();
            assertThat(channelInboundMapper.insertIgnore(900000010L, "pg-smoke-msg", now)).isEqualTo(1);
            assertThat(channelInboundMapper.insertIgnore(900000010L, "pg-smoke-msg", now)).isZero();
            assertThat(orgUnitMapper.insertMember(1L, 900000009L, 900000009L, now)).isEqualTo(1);
            assertThat(orgUnitMapper.insertMember(1L, 900000009L, 900000009L, now)).isZero();

            // ScheduledTaskMapper.claimRun（<=> → IS NOT DISTINCT FROM，含 null 与时间戳匹配）
            jdbcTemplate.update("""
                    INSERT INTO scheduled_tasks (id, workspace_id, session_id, name, cron_expression, prompt,
                                                 enabled, created_by, created_at, updated_at)
                    VALUES (?, 1, ?, 'pg-smoke-task', '0 9 * * * *', 'pg smoke', TRUE, 1, ?, ?)
                    """, 900000011L, 900000011L, ts, ts);
            Instant t1 = now.plusSeconds(10);
            Instant t2 = now.plusSeconds(20);
            assertThat(scheduledTaskMapper.claimRun(900000011L, null, t1, t1)).isEqualTo(1);
            assertThat(scheduledTaskMapper.claimRun(900000011L, null, t2, t2)).isZero();
            assertThat(scheduledTaskMapper.claimRun(900000011L, t1, t2, t2)).isEqualTo(1);
            assertThat(scheduledTaskMapper.find(900000011L, 1L).orElseThrow().lastRunAt)
                    .isEqualTo(t2.truncatedTo(ChronoUnit.MILLIS));

            // MessageMapper.insertBatch：多行 INSERT + useGeneratedKeys 回填（依赖 pgjdbc RETURNING）
            MessageRow msg1 = new MessageRow();
            msg1.sessionId = 900000012L;
            msg1.role = "USER";
            msg1.content = "pg-smoke-batch-1";
            msg1.createdAt = now;
            MessageRow msg2 = new MessageRow();
            msg2.sessionId = 900000012L;
            msg2.role = "ASSISTANT";
            msg2.content = "pg-smoke-batch-2";
            msg2.createdAt = now;
            assertThat(messageMapper.insertBatch(List.of(msg1, msg2))).isEqualTo(2);
            assertThat(msg1.id).isNotNull();
            assertThat(msg2.id).isNotNull().isGreaterThan(msg1.id);

            // SessionSummaryMapper.upsert（MySQL IF/VALUES → PG CASE/EXCLUDED）
            SessionSummaryRow summary = new SessionSummaryRow();
            summary.sessionId = 900000004L;
            summary.workspaceId = 1L;
            summary.summary = "s10";
            summary.coveredUntilMessageId = 10L;
            summary.createdAt = now;
            summary.updatedAt = now;
            sessionSummaryMapper.upsert(summary);
            summary.summary = "s5";
            summary.coveredUntilMessageId = 5L;
            sessionSummaryMapper.upsert(summary);
            assertThat(sessionSummaryMapper.find(900000004L).orElseThrow().summary).isEqualTo("s10");
            summary.summary = "s20";
            summary.coveredUntilMessageId = 20L;
            summary.updatedAt = now.plusSeconds(1);
            sessionSummaryMapper.upsert(summary);
            SessionSummaryRow after = sessionSummaryMapper.find(900000004L).orElseThrow();
            assertThat(after.summary).isEqualTo("s20");
            assertThat(after.coveredUntilMessageId).isEqualTo(20L);

            // KnowledgeRetrievalLogMapper.listGaps（JSON_OVERLAPS → JSONB @>）
            KnowledgeRetrievalLogRow log = new KnowledgeRetrievalLogRow();
            log.workspaceId = 1L;
            log.kbIdsJson = "[900000003]";
            log.source = "ADMIN";
            log.query = "pg-smoke-gap";
            log.mode = 0;
            log.candidates = 0;
            log.judged = 0;
            log.hits = 0;
            log.topScore = 0.0;
            log.rounds = 0;
            log.latencyMs = 0;
            log.noHit = 1;
            log.createdAt = now;
            knowledgeRetrievalLogMapper.insert(log);
            List<KnowledgeRetrievalLogMapper.GapRow> gaps = knowledgeRetrievalLogMapper.listGaps(
                    1L, 900000003L, now.minusSeconds(3600), 10);
            assertThat(gaps).extracting(row -> row.query).contains("pg-smoke-gap");
        } finally {
            jdbcTemplate.update("DELETE FROM acl_entries WHERE resource_type = 'PG_SMOKE' AND resource_id = 900000005");
            jdbcTemplate.update("DELETE FROM agent_token_quotas WHERE agent_profile_id = 900000006");
            jdbcTemplate.update("DELETE FROM extension_configs WHERE installation_id = 900000007");
            jdbcTemplate.update("DELETE FROM extension_global_configs WHERE extension_id = 'pg-smoke-ext'");
            jdbcTemplate.update("DELETE FROM extension_runtime_settings WHERE extension_id = 'pg-smoke-ext'");
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'pgSmoke.tmp'");
            jdbcTemplate.update("DELETE FROM external_agent_sessions WHERE session_id = 900000008");
            jdbcTemplate.update("DELETE FROM im_inbound_messages WHERE channel_id = 900000010");
            jdbcTemplate.update("DELETE FROM channel_inbound_messages WHERE channel_id = 900000010");
            jdbcTemplate.update("DELETE FROM org_unit_members WHERE org_unit_id = 900000009");
            jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE id = 900000011");
            jdbcTemplate.update("DELETE FROM session_summaries WHERE session_id = 900000004");
            jdbcTemplate.update("DELETE FROM messages WHERE session_id = 900000012");
            jdbcTemplate.update("DELETE FROM knowledge_retrieval_logs WHERE workspace_id = 1 AND kb_ids_json = '[900000003]'");
        }
    }

    private void cleanupKnowledge() {
        try {
            jdbcTemplate.update("DELETE FROM knowledge_chunks WHERE kb_id IN "
                    + "(SELECT id FROM knowledge_bases WHERE workspace_id = 1 AND kb_key = 'pg-smoke-kb')");
            jdbcTemplate.update("DELETE FROM knowledge_documents WHERE kb_id IN "
                    + "(SELECT id FROM knowledge_bases WHERE workspace_id = 1 AND kb_key = 'pg-smoke-kb')");
            jdbcTemplate.update("DELETE FROM knowledge_bases WHERE workspace_id = 1 AND kb_key = 'pg-smoke-kb'");
        } catch (RuntimeException ignored) {
            // ignore cleanup failure
        }
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> upload(String token, String kbKey, String fileName, byte[] bytes) throws Exception {
        String boundary = "----pg-smoke-" + System.nanoTime();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write("Content-Type: text/markdown\r\n\r\n".getBytes(StandardCharsets.UTF_8));
        body.write(bytes);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + port + "/api/v1/admin/knowledge-bases/" + kbKey + "/documents"))
                .timeout(Duration.ofSeconds(30))
                .header("Cookie", token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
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

    private static void await(java.util.function.BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (condition.getAsBoolean()) {
                    return;
                }
            } catch (RuntimeException ignored) {
                // retry until timeout
            }
            Thread.sleep(100);
        }
        assertThat(condition.getAsBoolean()).as("等待条件超时（%d ms）", timeoutMs).isTrue();
    }
}
