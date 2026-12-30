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

/** 未配置 PLUGENTO_APP_PACKAGE_SIGNING_KEY 时：导出不签名，导入带签名包明确报错（ADR-0085）。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AppPackageSigningUnconfiguredIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM agent_token_quotas WHERE agent_profile_id IN "
                + "(SELECT id FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'op-test-nokey-%')");
        jdbcTemplate.update("DELETE FROM agent_profiles WHERE workspace_id = 1 AND name LIKE 'op-test-nokey-%'");
    }

    @Test
    @DisplayName("未配置签名密钥：导出 signature 为空；导入带签名包 400 并提示未配置密钥")
    void unsigedExportAndSignedImportRejected() throws Exception {
        String admin = login("admin", "plugento-dev");
        String name = "op-test-nokey-agent-" + Long.toString(System.nanoTime(), 36);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", name);
        input.put("systemPrompt", "你是无密钥签名测试 Agent");
        input.put("icon", "📦");
        input.put("category", "测试");
        input.put("skillKeys", List.of());
        HttpResponse<String> created = send("POST", "/api/v1/agent-profiles", input, admin);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(200);
        long agentId = JSON.readTree(created.body()).path("id").asLong();
        try {
            HttpResponse<String> exported = send("GET",
                    "/api/v1/admin/app-packages/" + agentId + "/export", null, admin);
            assertThat(exported.statusCode()).as(exported.body()).isEqualTo(200);
            JsonNode pkg = JSON.readTree(exported.body());
            assertThat(pkg.hasNonNull("signature")).isFalse();
            assertThat(pkg.hasNonNull("signatureAlg")).isFalse();

            @SuppressWarnings("unchecked")
            Map<String, Object> signed = JSON.readValue(exported.body(), LinkedHashMap.class);
            signed.put("signature", "a".repeat(64));
            signed.put("signatureAlg", "HMAC-SHA256");
            HttpResponse<String> imported = send("POST", "/api/v1/admin/app-packages/import", signed, admin);
            assertThat(imported.statusCode()).isEqualTo(400);
            assertThat(imported.body()).contains("PLUGENTO_APP_PACKAGE_SIGNING_KEY");
        } finally {
            send("DELETE", "/api/v1/agent-profiles/" + agentId, null, admin);
        }
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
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
