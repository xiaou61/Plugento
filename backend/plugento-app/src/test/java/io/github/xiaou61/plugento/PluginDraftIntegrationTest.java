package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class PluginDraftIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM extension_install_versions WHERE installation_id IN "
                + "(SELECT id FROM extension_installations WHERE extension_id LIKE 'draft-probe-%')");
        jdbcTemplate.update("DELETE FROM extension_installations WHERE extension_id LIKE 'draft-probe-%'");
    }

    @Test
    @DisplayName("插件草稿生成：预览 → 校验 → 走现有 zip 安装/卸载链路，拒绝非法校验与重复 id")
    void previewAndInstallDraft() throws Exception {
        String admin = login();
        String id = "draft-probe-" + Long.toString(System.nanoTime(), 36);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("id", id);
        input.put("name", "草稿问候插件");
        input.put("description", "受控模板生成测试");
        input.put("toolName", "greet");
        input.put("toolDescription", "按名字问候");
        input.put("inputSchema", "{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}");
        input.put("responseTemplate", "你好 {name}");
        input.put("readOnly", true);

        HttpResponse<String> preview = send("POST", "/api/v1/extensions/drafts/preview", input, admin);
        assertThat(preview.statusCode()).as(preview.body()).isEqualTo(200);
        JsonNode pv = JSON.readTree(preview.body());
        assertThat(pv.path("manifestJson").asText()).contains(id).contains("\"trustLevel\":\"community\"")
                .contains("\"command\":[\"python3\",\"server.py\"]");
        assertThat(pv.path("serverPy").asText()).contains("TOOL_NAME = \"greet\"").contains("你好 {name}");

        // 非法 schema 与非法 toolName 被拒绝
        Map<String, Object> badSchema = new LinkedHashMap<>(input);
        badSchema.put("id", id + "-x");
        badSchema.put("inputSchema", "{\"type\":\"string\"}");
        assertThat(send("POST", "/api/v1/extensions/drafts/preview", badSchema, admin).statusCode()).isEqualTo(400);
        Map<String, Object> badTool = new LinkedHashMap<>(input);
        badTool.put("id", id + "-y");
        badTool.put("toolName", "1bad tool");
        assertThat(send("POST", "/api/v1/extensions/drafts/preview", badTool, admin).statusCode()).isEqualTo(400);

        HttpResponse<String> installed = send("POST", "/api/v1/extensions/drafts/install", input, admin);
        assertThat(installed.statusCode()).as(installed.body()).isEqualTo(200);
        JsonNode ext = JSON.readTree(installed.body());
        assertThat(ext.path("id").asText()).isEqualTo(id);
        assertThat(ext.path("version").asText()).isEqualTo("0.1.0");

        HttpResponse<String> list = send("GET", "/api/v1/extensions?page=1&size=100", null, admin);
        assertThat(list.body()).contains(id);

        // 重复 id 预览/安装被拒绝
        assertThat(send("POST", "/api/v1/extensions/drafts/preview", input, admin).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/v1/extensions/drafts/install", input, admin).statusCode()).isEqualTo(400);

        // 卸载后 id 可再次生成
        assertThat(send("DELETE", "/api/v1/extensions/" + id, null, admin).statusCode()).isEqualTo(204);
        assertThat(send("POST", "/api/v1/extensions/drafts/preview", input, admin).statusCode()).isEqualTo(200);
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
