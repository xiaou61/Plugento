package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class OrgIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private String run;

    @BeforeEach
    void setup() throws Exception {
        run = Long.toString(System.nanoTime(), 36);
        cleanup();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM org_unit_members WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM org_units WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM org_scim_tokens WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM org_policy_templates WHERE workspace_id = 1");
        jdbcTemplate.update("DELETE FROM workspace_settings WHERE workspace_id = 1 AND setting_key IN "
                + "('features.org','tools.progressive','intent.maxClarifyQuestions')");
        jdbcTemplate.update("DELETE FROM external_identities WHERE provider_kind = 'scim'");
        jdbcTemplate.update("DELETE FROM memberships WHERE user_id IN "
                + "(SELECT id FROM users WHERE username LIKE 'scim_%')");
        jdbcTemplate.update("DELETE FROM users WHERE username LIKE 'scim_%'");
    }

    @Test
    @DisplayName("组织治理：组织单元、SCIM 2.0 令牌鉴权 Users/Groups 同步与策略模板应用")
    void orgAndScimFlow() throws Exception {
        String admin = login();
        assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.org", true)), admin, null)
                .statusCode()).isEqualTo(200);

        // 未带 SCIM 令牌 → 401
        assertThat(send("GET", "/api/v1/scim/v2/Users", null, null, null).statusCode()).isEqualTo(401);

        HttpResponse<String> tokenResp = send("POST", "/api/v1/admin/org/scim-tokens",
                Map.of("name", "Okta 同步"), admin, null);
        assertThat(tokenResp.statusCode()).as(tokenResp.body()).isEqualTo(200);
        JsonNode tokenBody = JSON.readTree(tokenResp.body());
        String rawToken = tokenBody.path("rawToken").asText();
        assertThat(rawToken).startsWith("scim_");
        assertThat(tokenBody.path("token").path("tokenPrefix").asText()).isNotBlank();
        // 列表不回显明文
        assertThat(send("GET", "/api/v1/admin/org/scim-tokens", null, admin, null).body()).doesNotContain(rawToken);

        String userName = "scim_alice_" + run;
        HttpResponse<String> createdUser = send("POST", "/api/v1/scim/v2/Users",
                Map.of("userName", userName, "displayName", "SCIM Alice", "active", true), null, rawToken);
        assertThat(createdUser.statusCode()).as(createdUser.body()).isEqualTo(201);
        JsonNode user = JSON.readTree(createdUser.body());
        String userId = user.path("id").asText();
        assertThat(user.path("active").asBoolean()).isTrue();
        assertThat(user.path("userName").asText()).isEqualTo(userName);

        HttpResponse<String> listUsers = send("GET",
                "/api/v1/scim/v2/Users?filter=" + java.net.URLEncoder.encode("userName eq \"" + userName + "\"",
                        java.nio.charset.StandardCharsets.UTF_8), null, null, rawToken);
        assertThat(listUsers.statusCode()).as(listUsers.body()).isEqualTo(200);
        assertThat(JSON.readTree(listUsers.body()).path("totalResults").asInt()).isEqualTo(1);

        // 更新显示名并停用
        HttpResponse<String> disabled = send("PUT", "/api/v1/scim/v2/Users/" + userId,
                Map.of("userName", userName, "displayName", "SCIM Alice2", "active", false), null, rawToken);
        assertThat(disabled.statusCode()).as(disabled.body()).isEqualTo(200);
        assertThat(JSON.readTree(disabled.body()).path("active").asBoolean()).isFalse();
        assertThat(JSON.readTree(disabled.body()).path("displayName").asText()).isEqualTo("SCIM Alice2");

        // Groups → 组织单元 + 成员
        HttpResponse<String> createdGroup = send("POST", "/api/v1/scim/v2/Groups",
                Map.of("externalId", "g-" + run, "displayName", "研发部",
                        "members", List.of(Map.of("value", userId))), null, rawToken);
        assertThat(createdGroup.statusCode()).as(createdGroup.body()).isEqualTo(201);
        JsonNode group = JSON.readTree(createdGroup.body());
        String groupId = group.path("id").asText();
        assertThat(group.path("members").size()).isEqualTo(1);

        HttpResponse<String> units = send("GET", "/api/v1/admin/org/units", null, admin, null);
        assertThat(units.body()).contains("研发部").contains("\"memberCount\":1");
        assertThat(send("GET", "/api/v1/admin/org/units/" + groupId + "/members", null, admin, null).body())
                .contains(userId);

        HttpResponse<String> updatedGroup = send("PUT", "/api/v1/scim/v2/Groups/" + groupId,
                Map.of("displayName", "研发中心", "members", List.of()), null, rawToken);
        assertThat(updatedGroup.statusCode()).as(updatedGroup.body()).isEqualTo(200);
        assertThat(JSON.readTree(updatedGroup.body()).path("members").size()).isZero();
        assertThat(send("DELETE", "/api/v1/scim/v2/Groups/" + groupId, null, null, rawToken).statusCode())
                .isEqualTo(204);

        // 策略模板：创建并应用到工作区设置
        HttpResponse<String> template = send("POST", "/api/v1/admin/org/policy-templates",
                Map.of("name", "开发策略", "description", "渐进披露", "settingsJson",
                        "{\"tools.progressive\":true,\"intent.maxClarifyQuestions\":2}"), admin, null);
        assertThat(template.statusCode()).as(template.body()).isEqualTo(200);
        long templateId = JSON.readTree(template.body()).path("id").asLong();
        HttpResponse<String> applied = send("POST", "/api/v1/admin/org/policy-templates/" + templateId + "/apply",
                Map.of(), admin, null);
        assertThat(applied.statusCode()).as(applied.body()).isEqualTo(200);
        assertThat(JSON.readTree(applied.body()).path("applied").asInt()).isEqualTo(2);
        String settings = send("GET", "/api/v1/admin/settings", null, admin, null).body();
        assertThat(settings).contains("\"key\":\"tools.progressive\"").contains("\"value\":true");

        // 删除用户（SCIM DELETE 为停用）
        assertThat(send("DELETE", "/api/v1/scim/v2/Users/" + userId, null, null, rawToken).statusCode()).isEqualTo(204);
        JsonNode detail = JSON.readTree(send("GET", "/api/v1/scim/v2/Users/" + userId, null, null, rawToken).body());
        assertThat(detail.path("active").asBoolean()).isFalse();

        // 关闭模块后管理接口 404
        assertThat(send("PUT", "/api/v1/admin/settings", Map.of("values", Map.of("features.org", false)), admin, null)
                .statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/admin/org/units", null, admin, null).statusCode()).isEqualTo(404);
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null, null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String cookie, String bearer)
            throws Exception {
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
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
