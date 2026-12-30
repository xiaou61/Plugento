package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.external.persistence.ExternalAgentSessionMapper;
import io.github.xiaou61.plugento.external.persistence.ExternalAgentSessionRow;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryMapper;
import io.github.xiaou61.plugento.kernel.persistence.AclEntryRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaRow;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigMapper;
import io.github.xiaou61.plugento.kernel.persistence.ExtensionRuntimeSettingMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunFeedbackMapper;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.WorkspaceSettingMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeChunkMapper;
import io.github.xiaou61.plugento.knowledge.persistence.KnowledgeRetrievalLogMapper;
import io.github.xiaou61.plugento.knowledge.persistence.SessionSummaryMapper;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * MyBatis databaseId 注解分叉守卫（ADR-0087，纯内存，不连数据库）：
 * Configuration.databaseId=mysql / postgres 时，可重复注解必须分别选中 MySQL 与 PostgreSQL 语句。
 */
class DialectMapperStatementTest {

    private static final Class<?>[] MAPPERS = {
            AclEntryMapper.class, AgentTokenQuotaMapper.class, ExtensionConfigMapper.class,
            ExtensionRuntimeSettingMapper.class, RunFeedbackMapper.class, WorkspaceSettingMapper.class,
            ScheduledTaskMapper.class, ExternalAgentSessionMapper.class, SessionSummaryMapper.class,
            KnowledgeChunkMapper.class, KnowledgeRetrievalLogMapper.class
    };

    private static Configuration config(String databaseId) {
        Configuration configuration = new Configuration();
        configuration.setDatabaseId(databaseId);
        configuration.setMapUnderscoreToCamelCase(true);
        for (Class<?> mapper : MAPPERS) {
            configuration.addMapper(mapper);
        }
        return configuration;
    }

    private static String sql(Configuration config, Class<?> mapper, String method, Object param) {
        MappedStatement statement = config.getMappedStatement(mapper.getName() + "." + method);
        return statement.getBoundSql(param).getSql().replaceAll("\\s+", " ").trim();
    }

    private static Map<String, Object> lexicalParams() {
        Map<String, Object> p = new HashMap<>();
        p.put("workspaceId", 1L);
        p.put("kbIds", List.of(1L, 2L));
        p.put("query", "对账口径");
        p.put("limit", 5);
        p.put("tags", List.of("财务"));
        return p;
    }

    private static Map<String, Object> gapParams() {
        Map<String, Object> p = new HashMap<>();
        p.put("workspaceId", 1L);
        p.put("kbId", 2L);
        p.put("since", Instant.now());
        p.put("limit", 10);
        return p;
    }

    @Test
    @DisplayName("databaseId=mysql 选中 MySQL 方言语句")
    void mysqlSelectsMySqlStatements() {
        Configuration c = config("mysql");
        assertThat(sql(c, AclEntryMapper.class, "upsert", new AclEntryRow()))
                .contains("ON DUPLICATE KEY UPDATE").doesNotContain("ON CONFLICT");
        assertThat(sql(c, AgentTokenQuotaMapper.class, "upsert", new AgentTokenQuotaRow()))
                .contains("ON DUPLICATE KEY UPDATE");
        assertThat(sql(c, ExtensionConfigMapper.class, "upsert", new ExtensionConfigRowLike().row()))
                .contains("ON DUPLICATE KEY UPDATE");
        assertThat(sql(c, ExtensionRuntimeSettingMapper.class, "upsert",
                Map.of("extensionId", "e", "isolationMode", "WORKSPACE", "updatedAt", Instant.now())))
                .contains("ON DUPLICATE KEY UPDATE");
        assertThat(sql(c, RunFeedbackMapper.class, "upsert", new RunFeedbackRowLike().row()))
                .contains("ON DUPLICATE KEY UPDATE");
        assertThat(sql(c, RunFeedbackMapper.class, "deleteBySession", Map.of("sessionId", 1L)))
                .contains("DELETE f FROM");
        assertThat(sql(c, RunFeedbackMapper.class, "countSummaryByWorkspace", Map.of("workspaceId", 1L)))
                .contains("CASE WHEN f.rating = 'UP' THEN 1 ELSE 0 END");
        assertThat(sql(c, WorkspaceSettingMapper.class, "upsert",
                Map.of("workspaceId", 1L, "settingKey", "k", "valueJson", "{}", "updatedAt", Instant.now())))
                .contains("ON DUPLICATE KEY UPDATE");
        assertThat(sql(c, ScheduledTaskMapper.class, "claimRun",
                claimParams())).contains("last_run_at <=>").contains("enabled = TRUE");
        assertThat(sql(c, ExternalAgentSessionMapper.class, "upsert", new ExternalAgentSessionRow()))
                .contains("ON DUPLICATE KEY UPDATE");
        Map<String, Object> summary = new HashMap<>();
        summary.put("sessionId", 1L);
        summary.put("workspaceId", 1L);
        summary.put("summary", "s");
        summary.put("coveredUntilMessageId", 1L);
        summary.put("createdAt", Instant.now());
        summary.put("updatedAt", Instant.now());
        assertThat(sql(c, SessionSummaryMapper.class, "upsert", summary))
                .contains("ON DUPLICATE KEY UPDATE").contains("IF(");
        assertThat(sql(c, KnowledgeChunkMapper.class, "searchLexical", lexicalParams()))
                .contains("MATCH(c.index_text) AGAINST").contains("JSON_CONTAINS");
        assertThat(sql(c, KnowledgeChunkMapper.class, "searchLike", lexicalParams()))
                .contains("JSON_CONTAINS");
        assertThat(sql(c, KnowledgeRetrievalLogMapper.class, "listGaps", gapParams()))
                .contains("JSON_OVERLAPS");
    }

    @Test
    @DisplayName("databaseId=postgres 选中 PostgreSQL 方言语句")
    void postgresSelectsPostgresStatements() {
        Configuration c = config("postgres");
        assertThat(sql(c, AclEntryMapper.class, "upsert", new AclEntryRow()))
                .contains("ON CONFLICT (resource_type, resource_id, subject_type, subject_id, permission)")
                .doesNotContain("ON DUPLICATE KEY");
        assertThat(sql(c, AgentTokenQuotaMapper.class, "upsert", new AgentTokenQuotaRow()))
                .contains("ON CONFLICT (workspace_id, agent_profile_id, scope, user_id, window_type)");
        assertThat(sql(c, ExtensionConfigMapper.class, "upsert", new ExtensionConfigRowLike().row()))
                .contains("ON CONFLICT (installation_id, config_key)");
        assertThat(sql(c, ExtensionConfigMapper.class, "upsertGlobal", Map.of(
                "extensionId", "e", "configKey", "k", "valueEnc", "v", "isSecret", true, "updatedAt", Instant.now())))
                .contains("ON CONFLICT (extension_id, config_key)");
        assertThat(sql(c, ExtensionRuntimeSettingMapper.class, "upsert",
                Map.of("extensionId", "e", "isolationMode", "WORKSPACE", "updatedAt", Instant.now())))
                .contains("ON CONFLICT (extension_id)");
        assertThat(sql(c, RunFeedbackMapper.class, "upsert", new RunFeedbackRowLike().row()))
                .contains("ON CONFLICT (run_id, user_id)");
        assertThat(sql(c, RunFeedbackMapper.class, "deleteBySession", Map.of("sessionId", 1L)))
                .contains("DELETE FROM run_feedback WHERE id IN").doesNotContain("DELETE f FROM");
        assertThat(sql(c, WorkspaceSettingMapper.class, "upsert",
                Map.of("workspaceId", 1L, "settingKey", "k", "valueJson", "{}", "updatedAt", Instant.now())))
                .contains("ON CONFLICT (workspace_id, setting_key)");
        assertThat(sql(c, ScheduledTaskMapper.class, "claimRun", claimParams()))
                .contains("IS NOT DISTINCT FROM CAST(? AS TIMESTAMP)").doesNotContain("<=>");
        assertThat(sql(c, ExternalAgentSessionMapper.class, "upsert", new ExternalAgentSessionRow()))
                .contains("ON CONFLICT (session_id)");
        Map<String, Object> summary = new HashMap<>();
        summary.put("sessionId", 1L);
        summary.put("workspaceId", 1L);
        summary.put("summary", "s");
        summary.put("coveredUntilMessageId", 1L);
        summary.put("createdAt", Instant.now());
        summary.put("updatedAt", Instant.now());
        assertThat(sql(c, SessionSummaryMapper.class, "upsert", summary))
                .contains("ON CONFLICT (session_id)").contains("CASE WHEN session_summaries.covered_until_message_id");
        assertThat(sql(c, KnowledgeChunkMapper.class, "searchLexical", lexicalParams()))
                .contains("POSITION(LOWER(?)").contains("JSONB) @> jsonb_build_array")
                .doesNotContain("MATCH(").doesNotContain("JSON_CONTAINS");
        assertThat(sql(c, KnowledgeChunkMapper.class, "searchLike", lexicalParams()))
                .contains("JSONB) @> jsonb_build_array");
        assertThat(sql(c, KnowledgeRetrievalLogMapper.class, "listGaps", gapParams()))
                .contains("CAST(kb_ids_json AS JSONB) @> jsonb_build_array(CAST(? AS BIGINT))")
                .doesNotContain("JSON_OVERLAPS");
    }

    private static Map<String, Object> claimParams() {
        Map<String, Object> p = new HashMap<>();
        p.put("id", 1L);
        p.put("expectedLastRunAt", null);
        p.put("lastRunAt", Instant.now());
        p.put("updatedAt", Instant.now());
        return p;
    }

    /** 避免引入 Row 构造差异：直接 new 行对象并赋值。 */
    private static final class ExtensionConfigRowLike {
        io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow row() {
            io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow row =
                    new io.github.xiaou61.plugento.kernel.persistence.ExtensionConfigRow();
            row.installationId = 1L;
            row.configKey = "k";
            row.valueEnc = "v";
            row.isSecret = true;
            row.updatedAt = Instant.now();
            return row;
        }
    }

    private static final class RunFeedbackRowLike {
        io.github.xiaou61.plugento.kernel.persistence.RunFeedbackRow row() {
            io.github.xiaou61.plugento.kernel.persistence.RunFeedbackRow row =
                    new io.github.xiaou61.plugento.kernel.persistence.RunFeedbackRow();
            row.workspaceId = 1L;
            row.runId = 1L;
            row.userId = 1L;
            row.rating = "UP";
            row.createdAt = Instant.now();
            row.updatedAt = Instant.now();
            return row;
        }
    }
}
