package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** rc.5 ACL 治理：ORG 组织单元主体（上级继承）、DENY 优先、统一查询与判定接口、组织单元删除清理。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AclGovernanceIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    @DisplayName("ACL 组织单元主体与统一查询：ORG 继承、DENY 优先、权限判定、工作区隔离与单元删除清理")
    void orgSubjectAndUnifiedQuery() throws Exception {
        String admin = login("admin", "plugento-dev");
        List<Long> unitIds = new ArrayList<>();
        List<Long> memberIds = new ArrayList<>();
        List<Long> sessionIds = new ArrayList<>();
        long agentId = -1;
        String m1Token = null;
        try {
            assertThat(sendJson("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("features.org", true)), admin).statusCode()).isEqualTo(200);
            Member m1 = createMember(admin, "ACL 组织甲");
            m1Token = m1.token;
            Member m2 = createMember(admin, "ACL 组织乙");
            memberIds.add(m1.id);
            memberIds.add(m2.id);
            agentId = createAgent(admin, "ACL 组织测试 Agent");
            long parentId = createUnit(admin, "ACL 研发部 " + System.nanoTime(), null);
            unitIds.add(parentId);
            long childId = createUnit(admin, "ACL 后端组 " + System.nanoTime(), parentId);
            unitIds.add(childId);
            assertThat(sendJson("POST", "/api/v1/admin/org/units/" + childId + "/members",
                    Map.of("userId", m1.id), admin).statusCode()).isEqualTo(204);

            // 无条目默认允许：m1、m2 均可见 Agent
            assertThat(agentVisible(m1.token, agentId)).isTrue();
            assertThat(agentVisible(m2.token, agentId)).isTrue();

            // 1) ORG（父单元）ALLOW：子单元成员 m1 继承可用，非组织成员 m2 不可见且不能建会话
            HttpResponse<String> granted = grant(admin, agentId, "ORG", String.valueOf(parentId), "ALLOW");
            assertThat(granted.statusCode()).as(granted.body()).isEqualTo(200);
            JsonNode orgEntry = JSON.readTree(granted.body());
            assertThat(orgEntry.path("subjectType").asText()).isEqualTo("ORG");
            assertThat(orgEntry.path("subjectId").asText()).isEqualTo(String.valueOf(parentId));
            assertThat(orgEntry.path("effect").asText()).isEqualTo("ALLOW");
            assertThat(agentVisible(m1.token, agentId)).isTrue();
            HttpResponse<String> m1Session = createSession(m1.token, agentId);
            assertThat(m1Session.statusCode()).as(m1Session.body()).isEqualTo(200);
            sessionIds.add(JSON.readTree(m1Session.body()).path("id").asLong());
            assertThat(agentVisible(m2.token, agentId)).isFalse();
            assertThat(createSession(m2.token, agentId).statusCode()).isEqualTo(403);

            // 统一权限判定接口（含 ADMIN 恒放行、模拟上级/下级查询）
            long adminId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE username = 'admin'", Long.class);
            assertThat(check(admin, agentId, m1.id)).isTrue();
            assertThat(check(admin, agentId, m2.id)).isFalse();
            assertThat(check(admin, agentId, adminId)).isTrue();

            // 2) ROLE MEMBER ALLOW：m2 命中 ROLE，m1 仍命中 ORG
            HttpResponse<String> roleGrant = grant(admin, agentId, "ROLE", "MEMBER", "ALLOW");
            assertThat(roleGrant.statusCode()).as(roleGrant.body()).isEqualTo(200);
            long roleEntryId = JSON.readTree(roleGrant.body()).path("id").asLong();
            assertThat(agentVisible(m2.token, agentId)).isTrue();

            // 3) ORG 父单元改 DENY（同条目 upsert）：DENY 优先，m1 被拒；m2 仅命中 ROLE ALLOW 仍允许
            HttpResponse<String> deny = grant(admin, agentId, "ORG", String.valueOf(parentId), "DENY");
            assertThat(deny.statusCode()).as(deny.body()).isEqualTo(200);
            assertThat(JSON.readTree(deny.body()).path("id").asLong()).isEqualTo(orgEntry.path("id").asLong());
            assertThat(JSON.readTree(deny.body()).path("effect").asText()).isEqualTo("DENY");
            assertThat(agentVisible(m1.token, agentId)).isFalse();
            assertThat(createSession(m1.token, agentId).statusCode()).isEqualTo(403);
            assertThat(agentVisible(m2.token, agentId)).isTrue();
            assertThat(check(admin, agentId, m1.id)).isFalse();
            assertThat(check(admin, agentId, m2.id)).isTrue();

            // 4) 恢复 ORG ALLOW 并撤销 ROLE：m1 允许、m2 拒绝；移出子单元后 m1 失效，重新加入后恢复
            assertThat(grant(admin, agentId, "ORG", String.valueOf(parentId), "ALLOW").statusCode()).isEqualTo(200);
            assertThat(delete("/api/v1/acl/agent/" + agentId + "/" + roleEntryId, admin).statusCode()).isEqualTo(204);
            assertThat(agentVisible(m1.token, agentId)).isTrue();
            assertThat(agentVisible(m2.token, agentId)).isFalse();
            assertThat(delete("/api/v1/admin/org/units/" + childId + "/members/" + m1.id, admin).statusCode())
                    .isEqualTo(204);
            assertThat(agentVisible(m1.token, agentId)).isFalse();
            assertThat(sendJson("POST", "/api/v1/admin/org/units/" + childId + "/members",
                    Map.of("userId", m1.id), admin).statusCode()).isEqualTo(204);
            assertThat(agentVisible(m1.token, agentId)).isTrue();

            // 5) 管理端统一查询：条件过滤与分页（仅 ADMIN）
            JsonNode page = JSON.readTree(get("/api/v1/acl/entries?resourceType=agent&resourceId=" + agentId
                    + "&page=1&size=1", admin).body());
            assertThat(page.path("total").asLong()).isEqualTo(1);
            assertThat(page.path("items").size()).isEqualTo(1);
            assertThat(page.path("items").get(0).path("subjectType").asText()).isEqualTo("ORG");
            assertThat(JSON.readTree(get("/api/v1/acl/entries?resourceType=agent&resourceId=" + agentId
                    + "&page=2&size=1", admin).body()).path("items").size()).isZero();
            JsonNode bySubject = JSON.readTree(get("/api/v1/acl/entries?subjectType=ORG&subjectId=" + parentId
                    + "&page=1&size=10", admin).body());
            assertThat(bySubject.path("total").asLong()).isGreaterThanOrEqualTo(1);
            assertThat(bySubject.path("items").toString()).contains("\"resourceId\":" + agentId);
            assertThat(get("/api/v1/acl/entries", admin).statusCode()).isEqualTo(200);
            assertThat(get("/api/v1/acl/entries", m1.token).statusCode()).isEqualTo(403);

            // 6) ORG 主体校验：非数字或不存在的工作区组织单元拒绝
            assertThat(grant(admin, agentId, "ORG", "abc", "ALLOW").statusCode()).isEqualTo(400);
            assertThat(grant(admin, agentId, "ORG", "999999999", "ALLOW").statusCode()).isEqualTo(400);

            // 7) 工作区隔离：其他工作区同资源同主体的 DENY 条目不影响本工作区判定与查询
            jdbcTemplate.update("INSERT INTO acl_entries (workspace_id, resource_type, resource_id, subject_type, "
                    + "subject_id, permission, effect, created_by, created_at, updated_at) VALUES (?, 'agent', ?, "
                    + "'USER', ?, 'USE', 'DENY', 1, NOW(3), NOW(3))", 2L, agentId, String.valueOf(m1.id));
            assertThat(check(admin, agentId, m1.id)).isTrue();
            assertThat(JSON.readTree(get("/api/v1/acl/entries?resourceType=agent&resourceId=" + agentId
                    + "&subjectType=USER", admin).body()).path("total").asLong()).isZero();

            // 8) 删除组织单元联动清理其 ORG 条目
            long tempUnitId = createUnit(admin, "ACL 临时组 " + System.nanoTime(), null);
            unitIds.add(tempUnitId);
            assertThat(grant(admin, agentId, "ORG", String.valueOf(tempUnitId), "ALLOW").statusCode())
                    .isEqualTo(200);
            assertThat(JSON.readTree(get("/api/v1/acl/entries?subjectType=ORG&subjectId=" + tempUnitId, admin).body())
                    .path("total").asLong()).isEqualTo(1);
            assertThat(delete("/api/v1/admin/org/units/" + tempUnitId, admin).statusCode()).isEqualTo(204);
            unitIds.remove(Long.valueOf(tempUnitId));
            assertThat(JSON.readTree(get("/api/v1/acl/entries?subjectType=ORG&subjectId=" + tempUnitId, admin).body())
                    .path("total").asLong()).isZero();

            // 9) 审计：acl.grant / acl.revoke 落审计且 target_id 精确到资源
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'acl.grant' AND target_id = ?",
                    Long.class, "agent/" + agentId)).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'acl.revoke' AND target_id = ?",
                    Long.class, "agent/" + agentId)).isGreaterThanOrEqualTo(1);
        } finally {
            for (Long sessionId : sessionIds) {
                if (m1Token != null) {
                    delete("/api/v1/sessions/" + sessionId, m1Token);
                }
            }
            if (agentId > 0) {
                jdbcTemplate.update("DELETE FROM acl_entries WHERE resource_type = 'agent' AND resource_id = ?",
                        agentId);
                delete("/api/v1/agent-profiles/" + agentId, admin);
            }
            jdbcTemplate.update("DELETE FROM acl_entries WHERE workspace_id = 2 AND resource_type = 'agent' "
                    + "AND resource_id = ?", agentId);
            for (Long unitId : unitIds) {
                jdbcTemplate.update("DELETE FROM org_unit_members WHERE org_unit_id = ?", unitId);
                jdbcTemplate.update("DELETE FROM org_units WHERE id = ?", unitId);
            }
            for (Long memberId : memberIds) {
                delete("/api/v1/members/" + memberId, admin);
            }
            jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key = 'features.org'");
        }
    }

    private long createUnit(String admin, String name, Long parentId) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        if (parentId != null) {
            body.put("parentId", parentId);
        }
        HttpResponse<String> created = sendJson("POST", "/api/v1/admin/org/units", body, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private HttpResponse<String> grant(String admin, long agentId, String subjectType, String subjectId,
            String effect) throws Exception {
        return sendJson("POST", "/api/v1/acl/agent/" + agentId, Map.of("subjectType", subjectType,
                "subjectId", subjectId, "permission", "USE", "effect", effect), admin);
    }

    private boolean check(String admin, long agentId, long userId) throws Exception {
        HttpResponse<String> response = get("/api/v1/acl/agent/" + agentId + "/check?userId=" + userId
                + "&permission=USE", admin);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body()).path("allowed").asBoolean();
    }

    private boolean agentVisible(String token, long agentId) throws Exception {
        HttpResponse<String> response = get("/api/v1/agents", token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        for (JsonNode item : JSON.readTree(response.body())) {
            if (item.path("id").asLong() == agentId) {
                return true;
            }
        }
        return false;
    }

    private HttpResponse<String> createSession(String token, long agentId) throws Exception {
        return sendJson("POST", "/api/v1/sessions", Map.of("title", "ACL 组织会话 " + System.nanoTime(),
                "agentProfileId", agentId), token);
    }

    private record Member(long id, String token, String displayName) {}

    private Member createMember(String admin, String prefix) throws Exception {
        String username = "acl_" + System.nanoTime();
        String displayName = prefix + "_" + System.nanoTime() % 100000;
        HttpResponse<String> created = sendJson("POST", "/api/v1/members", Map.of(
                "username", username, "password", "member-pass-123",
                "displayName", displayName, "role", "MEMBER"), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long id = JSON.readTree(created.body()).path("id").asLong();
        return new Member(id, login(username, "member-pass-123"), displayName);
    }

    private long createAgent(String admin, String name) throws Exception {
        HttpResponse<String> created = sendJson("POST", "/api/v1/agent-profiles", Map.of(
                "name", name + " " + System.nanoTime(), "category", "测试", "icon", "🧪",
                "systemPrompt", "你是测试 Agent", "skillKeys", List.of()), admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        return JSON.readTree(created.body()).path("id").asLong();
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = sendJson("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> sendJson(String method, String path, Object body, String token) throws Exception {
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
