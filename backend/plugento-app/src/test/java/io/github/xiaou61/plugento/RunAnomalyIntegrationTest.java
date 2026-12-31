package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RunAnomalyIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private Long createdSessionId;
    private Long createdRunId;

    @AfterEach
    void cleanup() {
        if (createdRunId != null) {
            jdbcTemplate.update("DELETE FROM run_anomalies WHERE run_id = ?", createdRunId);
            jdbcTemplate.update("DELETE FROM session_events WHERE run_id = ?", createdRunId);
        }
        if (createdSessionId != null) {
            jdbcTemplate.update("DELETE FROM messages WHERE session_id = ?", createdSessionId);
            jdbcTemplate.update("DELETE FROM runs WHERE session_id = ?", createdSessionId);
            jdbcTemplate.update("DELETE FROM sessions WHERE id = ?", createdSessionId);
        }
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.observability'");
        createdSessionId = null;
        createdRunId = null;
    }

    @Test
    @DisplayName("运行异常巡检：失败工具 + 成功话术 → 手动扫描命中、幂等重扫、Trace 带异常、模块关闭 404")
    void scanAndQueryAnomalies() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.observability", true)), admin).statusCode()).isEqualTo(200);
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        String title = "AnomalyProbe-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO sessions (workspace_id, user_id, title, created_at, updated_at)
                VALUES (1, 1, ?, ?, ?)
                """, title, Timestamp.from(now), Timestamp.from(now));
        long sessionId = jdbcTemplate.queryForObject(
                "SELECT id FROM sessions WHERE title = ?", Long.class, title);
        createdSessionId = sessionId;
        jdbcTemplate.update("""
                INSERT INTO runs (session_id, agent_kind, status, prompt_tokens, completion_tokens, started_at, finished_at)
                VALUES (?, 'NATIVE', 'COMPLETED', 100, 20, ?, ?)
                """, sessionId, Timestamp.from(now.minusSeconds(1)), Timestamp.from(now));
        long runId = jdbcTemplate.queryForObject(
                "SELECT MAX(id) FROM runs WHERE session_id = ?", Long.class, sessionId);
        createdRunId = runId;
        jdbcTemplate.update("""
                INSERT INTO messages (session_id, role, content, run_id, created_at)
                VALUES (?, 'USER', '把报告保存到文件', ?, ?)
                """, sessionId, runId, Timestamp.from(now));
        insertEvent(sessionId, runId, 1, "TOOL_CALL",
                "{\"toolCallId\":\"c1\",\"toolName\":\"write_report\",\"argumentsJson\":\"{}\"}", now);
        insertEvent(sessionId, runId, 2, "TOOL_RESULT",
                "{\"toolCallId\":\"c1\",\"error\":true,\"output\":\"权限不足\"}", now);
        insertEvent(sessionId, runId, 3, "ASSISTANT_MESSAGE",
                "{\"content\":\"报告已保存\"}", now);

        HttpResponse<String> scan = send("POST",
                "/api/v1/admin/observability/anomalies/scan?sinceMinutes=60", Map.of(), admin);
        assertThat(scan.statusCode()).as(scan.body()).isEqualTo(200);
        JsonNode scanBody = JSON.readTree(scan.body());
        assertThat(scanBody.path("scanned").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(scanBody.path("flagged").asInt()).isGreaterThanOrEqualTo(1);

        HttpResponse<String> list = send("GET",
                "/api/v1/admin/observability/anomalies?runIds=" + runId + "&page=1&size=10", null, admin);
        assertThat(list.statusCode()).as(list.body()).isEqualTo(200);
        JsonNode page = JSON.readTree(list.body());
        assertThat(page.path("total").asLong()).isEqualTo(1);
        JsonNode anomaly = page.path("items").get(0);
        assertThat(anomaly.path("rule").asText()).isEqualTo("FALSE_SUCCESS");
        assertThat(anomaly.path("severity").asText()).isEqualTo("HIGH");
        assertThat(anomaly.path("summary").asText()).contains("write_report");
        assertThat(anomaly.path("evidenceJson").asText()).contains("报告已保存");

        Timestamp detectedAt = jdbcTemplate.queryForObject(
                "SELECT detected_at FROM run_anomalies WHERE run_id = ?", Timestamp.class, runId);
        Thread.sleep(30);
        assertThat(send("POST", "/api/v1/admin/observability/anomalies/scan?sinceMinutes=60",
                Map.of(), admin).statusCode()).isEqualTo(200);
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM run_anomalies WHERE run_id = ?", Integer.class, runId);
        assertThat(rows).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT detected_at FROM run_anomalies WHERE run_id = ?", Timestamp.class, runId))
                .isEqualTo(detectedAt);

        HttpResponse<String> trace = send("GET", "/api/v1/admin/runs/" + runId + "/trace", null, admin);
        assertThat(trace.statusCode()).as(trace.body()).isEqualTo(200);
        assertThat(JSON.readTree(trace.body()).path("anomalies").size()).isEqualTo(1);

        HttpResponse<String> overview = send("GET", "/api/v1/admin/observability/overview?window=15", null, admin);
        assertThat(overview.statusCode()).as(overview.body()).isEqualTo(200);
        assertThat(JSON.readTree(overview.body()).path("byAgent").isArray()).isTrue();

        assertThat(send("PUT", "/api/v1/admin/settings",
                Map.of("values", Map.of("features.observability", false)), admin).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/admin/observability/anomalies?page=1&size=10", null, admin).statusCode())
                .isEqualTo(404);
        assertThat(send("POST", "/api/v1/admin/observability/anomalies/scan", Map.of(), admin).statusCode())
                .isEqualTo(404);
    }

    private void insertEvent(long sessionId, long runId, int seq, String type, String payload, Instant at) {
        jdbcTemplate.update("""
                INSERT INTO session_events (session_id, run_id, seq, type, payload_json, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, sessionId, runId, seq, type, payload, Timestamp.from(at));
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (cookie != null) {
            builder.header("Cookie", cookie);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
