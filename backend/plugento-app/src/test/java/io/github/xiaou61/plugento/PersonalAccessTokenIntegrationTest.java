package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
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

/** 个人访问令牌（ADR-0068）：创建/只显示一次/哈希存储、scope 只读与写入、有效期、吊销、成员隔离与审计。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PersonalAccessTokenIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM personal_access_tokens WHERE name LIKE 'pat-test-%'");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE setting_key = 'knowledge.topK'");
    }

    @Test
    @DisplayName("PAT：创建只回显一次、只读/写入 scope、成员隔离、吊销与过期")
    void personalAccessTokenFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        String memberName = "pat_member_" + System.nanoTime();
        long memberId = -1;
        try {
            // 1. 创建只读令牌：明文只返回一次，列表只有前缀
            HttpResponse<String> readResp = send("POST", "/api/v1/pats",
                    Map.of("name", "pat-test-read", "scopes", List.of("read"), "expiresInDays", 30), admin);
            assertThat(readResp.statusCode()).as(readResp.body()).isEqualTo(200);
            JsonNode readNode = JSON.readTree(readResp.body());
            long readId = readNode.path("id").asLong();
            String readToken = readNode.path("token").asText();
            assertThat(readToken).startsWith("pat_");
            assertThat(readNode.path("tokenPrefix").asText()).isEqualTo(readToken.substring(0, 12));
            assertThat(readNode.path("scopes").toString()).contains("read");
            assertThat(send("GET", "/api/v1/pats", null, admin).body())
                    .contains("pat-test-read").contains(readToken.substring(0, 12)).doesNotContain(readToken);

            // 2. PAT Bearer 鉴权：/auth/me 与只读 GET 可用，写接口被 scope 拒绝
            HttpResponse<String> me = sendBearer("GET", "/api/v1/auth/me", null, readToken);
            assertThat(me.statusCode()).as(me.body()).isEqualTo(200);
            assertThat(me.body()).contains("admin");
            assertThat(sendBearer("GET", "/api/v1/admin/settings", null, readToken).statusCode()).isEqualTo(200);
            HttpResponse<String> deniedWrite = sendBearer("POST", "/api/v1/admin/settings",
                    Map.of("values", Map.of("knowledge.topK", 6)), readToken);
            assertThat(deniedWrite.statusCode()).isEqualTo(403);
            assertThat(deniedWrite.body()).contains("缺少所需权限范围：write");
            assertThat(sendBearer("GET", "/api/v1/pats", null, readToken).statusCode()).isEqualTo(403);

            // 3. 写入令牌包含 read + write，可调用写接口
            HttpResponse<String> writeResp = send("POST", "/api/v1/pats",
                    Map.of("name", "pat-test-write", "scopes", List.of("write"), "expiresInDays", 30), admin);
            assertThat(writeResp.statusCode()).as(writeResp.body()).isEqualTo(200);
            JsonNode writeNode = JSON.readTree(writeResp.body());
            long writeId = writeNode.path("id").asLong();
            String writeToken = writeNode.path("token").asText();
            assertThat(writeNode.path("scopes").toString()).contains("read").contains("write");
            HttpResponse<String> wrote = sendBearer("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("knowledge.topK", 6)), writeToken);
            assertThat(wrote.statusCode()).as(wrote.body()).isEqualTo(200);
            assertThat(send("PUT", "/api/v1/admin/settings",
                    Map.of("values", Map.of("knowledge.topK", 5)), admin).statusCode()).isEqualTo(200);

            // 4. 成员只能管理自己的令牌，且 PAT 继承成员角色（不能访问管理端）
            Map<String, Object> member = new LinkedHashMap<>();
            member.put("username", memberName);
            member.put("password", "member-pass-123");
            member.put("displayName", "PAT 测试成员");
            member.put("role", "MEMBER");
            HttpResponse<String> createdMember = send("POST", "/api/v1/members", member, admin);
            assertThat(createdMember.statusCode()).as(createdMember.body()).isEqualTo(200);
            memberId = JSON.readTree(createdMember.body()).get("id").asLong();
            String memberCookie = login(memberName, "member-pass-123");
            HttpResponse<String> memberPatResp = send("POST", "/api/v1/pats",
                    Map.of("name", "pat-test-member", "scopes", List.of("read", "write"), "expiresInDays", 30),
                    memberCookie);
            assertThat(memberPatResp.statusCode()).as(memberPatResp.body()).isEqualTo(200);
            String memberToken = JSON.readTree(memberPatResp.body()).path("token").asText();
            assertThat(sendBearer("GET", "/api/v1/agents", null, memberToken).statusCode()).isEqualTo(200);
            HttpResponse<String> memberAdmin = sendBearer("GET", "/api/v1/admin/settings", null, memberToken);
            assertThat(memberAdmin.statusCode()).isEqualTo(403);
            assertThat(memberAdmin.body()).contains("需要管理员权限");
            assertThat(send("DELETE", "/api/v1/pats/" + readId, null, memberCookie).statusCode()).isEqualTo(404);
            assertThat(sendBearer("GET", "/api/v1/auth/me", null, readToken).statusCode()).isEqualTo(200);

            // 5. 吊销后立即 401
            assertThat(send("DELETE", "/api/v1/pats/" + readId, null, admin).statusCode()).isEqualTo(204);
            assertThat(sendBearer("GET", "/api/v1/auth/me", null, readToken).statusCode()).isEqualTo(401);

            // 6. 过期后 401
            jdbcTemplate.update(
                    "UPDATE personal_access_tokens SET expires_at = DATE_SUB(NOW(3), INTERVAL 1 DAY) WHERE id = ?",
                    writeId);
            HttpResponse<String> expired = sendBearer("GET", "/api/v1/auth/me", null, writeToken);
            assertThat(expired.statusCode()).isEqualTo(401);
            assertThat(expired.body()).contains("已过期");

            // 7. 成员被移除后其 PAT 同步清理（401）
            assertThat(send("DELETE", "/api/v1/members/" + memberId, null, admin).statusCode()).isEqualTo(204);
            memberId = -1;
            assertThat(sendBearer("GET", "/api/v1/auth/me", null, memberToken).statusCode()).isEqualTo(401);

            // 8. 审计记录 pat.create / pat.revoke，且不包含令牌明文
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action IN ('pat.create', 'pat.revoke')", Long.class))
                    .isGreaterThanOrEqualTo(3);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'pat.create' AND request_json LIKE ?",
                    Long.class, "%" + readToken + "%")).isZero();
        } finally {
            if (memberId > 0) {
                send("DELETE", "/api/v1/members/" + memberId, null, admin);
            }
        }
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> response = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(response.statusCode()).isEqualTo(200);
        return response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie) throws Exception {
        return sendRequest(method, path, body, cookie == null ? null : "Cookie", cookie);
    }

    private HttpResponse<String> sendBearer(String method, String path, Object body, String token) throws Exception {
        return sendRequest(method, path, body, "Authorization", "Bearer " + token);
    }

    private HttpResponse<String> sendRequest(String method, String path, Object body, String headerName,
            String headerValue) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30));
        if (body != null) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (headerName != null) {
            builder.header(headerName, headerValue);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
