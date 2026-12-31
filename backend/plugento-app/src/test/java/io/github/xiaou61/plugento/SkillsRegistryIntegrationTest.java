package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.common.util.Utils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 0.0.2-rc.2 主题 #217：Agent Skills（SKILL.md）导入导出 + 知识库 Server Card / 发现接口校验（ADR-0102）。
 *
 * <p>与大多数集成测试使用同一 Spring 上下文配置（不额外增加连接池上下文）；官方 Registry 查询、
 * SSRF/限流/降级逻辑由 {@code McpRegistryServiceTest} 用本地假 Registry 覆盖。</p>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SkillsRegistryIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SKILL_MD = """
            ---
            name: it-review-helper
            description: Review pull requests for common issues
            license: MIT
            compatibility: Pure text
            metadata:
              author: example
            allowed-tools: Read Grep
            ---

            Review the diff carefully and list risky changes.
            """;

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    @DisplayName("SKILL.md 导入（单文件/目录/zip 校验）→ 列表展示来源与信任 → 导出标准 zip 包")
    void skillImportAndExportFlow() throws Exception {
        String access = login();
        List<Long> createdIds = new ArrayList<>();
        try {
            assertThat(send("POST", "/api/v1/admin/skills/import",
                    Map.of("content", SKILL_MD), null, "application/json").statusCode()).isEqualTo(401);

            HttpResponse<String> imported = send("POST", "/api/v1/admin/skills/import",
                    Map.of("content", SKILL_MD), access, "application/json");
            assertThat(imported.statusCode()).as(imported.body()).isEqualTo(200);
            JsonNode skill = JSON.readTree(imported.body()).get("skill");
            long id = skill.get("id").asLong();
            createdIds.add(id);
            assertThat(skill.get("key").asText()).isEqualTo("it-review-helper");
            assertThat(skill.get("source").asText()).isEqualTo("import");
            assertThat(skill.get("trustLevel").asText()).isEqualTo("community");
            assertThat(skill.get("license").asText()).isEqualTo("MIT");
            assertThat(skill.get("compatibility").asText()).isEqualTo("Pure text");
            assertThat(skill.get("metadata").get("author").asText()).isEqualTo("example");
            assertThat(skill.get("allowedTools").get(0).asText()).isEqualTo("Read");
            assertThat(skill.get("contentHash").asText()).hasSize(64);
            assertThat(JSON.readTree(imported.body()).get("warnings").toString()).contains("allowed-tools");

            // 重复导入 / 非法 frontmatter / 目录名不一致 / zip 路径穿越均 400
            assertThat(send("POST", "/api/v1/admin/skills/import", Map.of("content", SKILL_MD), access, "application/json")
                    .statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/skills/import",
                    Map.of("content", "# no frontmatter"), access, "application/json").statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/skills/import",
                    Map.of("files", List.of(Map.of("path", "other-dir/SKILL.md", "content", SKILL_MD))),
                    access, "application/json").statusCode()).isEqualTo(400);
            assertThat(send("POST", "/api/v1/admin/skills/import",
                    Map.of("zipBase64", Base64.getEncoder().encodeToString(zip(Map.of("../evil/SKILL.md", SKILL_MD)))),
                    access, "application/json").statusCode()).isEqualTo(400);

            // 目录导入（含被忽略的脚本文件）
            String dirSkill = SKILL_MD.replace("it-review-helper", "it-dir-helper");
            HttpResponse<String> dirImported = send("POST", "/api/v1/admin/skills/import",
                    Map.of("files", List.of(
                            Map.of("path", "it-dir-helper/SKILL.md", "content", dirSkill),
                            Map.of("path", "it-dir-helper/scripts/run.py", "content", "print(1)"))),
                    access, "application/json");
            assertThat(dirImported.statusCode()).as(dirImported.body()).isEqualTo(200);
            createdIds.add(JSON.readTree(dirImported.body()).get("skill").get("id").asLong());
            assertThat(JSON.readTree(dirImported.body()).get("ignoredFiles").toString()).contains("scripts/run.py");

            // 列表视图带来源与信任标签
            HttpResponse<String> listed = send("GET", "/api/v1/admin/skills?page=1&size=50", null, access, null);
            assertThat(listed.statusCode()).isEqualTo(200);
            assertThat(listed.body()).contains("it-review-helper").contains("\"source\":\"import\"")
                    .contains("\"trustLevel\":\"community\"");

            // 导出 zip 包：<name>/SKILL.md，可重新解析且保留 frontmatter 元数据
            HttpResponse<byte[]> exported = download("/api/v1/admin/skills/" + id + "/export", access);
            assertThat(exported.statusCode()).isEqualTo(200);
            assertThat(exported.headers().firstValue("Content-Type").orElse("")).contains("application/zip");
            assertThat(exported.headers().firstValue("Content-Disposition").orElse(""))
                    .contains("attachment").contains("it-review-helper.zip");
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(exported.body()), StandardCharsets.UTF_8)) {
                ZipEntry entry = zip.getNextEntry();
                assertThat(entry.getName()).isEqualTo("it-review-helper/SKILL.md");
                String markdown = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(markdown).contains("name: it-review-helper").contains("license: MIT")
                        .contains("allowed-tools: Read Grep").contains("Review the diff carefully");
            }
            assertThat(download("/api/v1/admin/skills/999999999/export", access).statusCode()).isEqualTo(404);
        } finally {
            for (Long id : createdIds) {
                send("DELETE", "/api/v1/admin/skills/" + id, null, access, null);
            }
        }
    }

    @Test
    @DisplayName("MCP 发现接口：鉴权、参数校验（不触达外部）与知识库 Server Card 生成")
    void mcpRegistryValidationAndServerCard() throws Exception {
        String access = login();
        assertThat(send("GET", "/api/v1/admin/mcp-registry/search?q=pdf", null, null, null).statusCode())
                .isEqualTo(401);

        // 参数校验在访问外部 Registry 之前完成：q > 100 / cursor > 200 直接 400
        assertThat(send("GET", "/api/v1/admin/mcp-registry/search?q=" + "x".repeat(101), null, access, null)
                .statusCode()).isEqualTo(400);
        assertThat(send("GET", "/api/v1/admin/mcp-registry/search?cursor=" + "c".repeat(201), null, access, null)
                .statusCode()).isEqualTo(400);

        // Server Card 生成：知识库 MCP 端点、不含凭据
        HttpResponse<String> card = send("GET", "/api/v1/admin/mcp-registry/server-card", null, access, null);
        assertThat(card.statusCode()).as(card.body()).isEqualTo(200);
        JsonNode cardNode = JSON.readTree(card.body());
        assertThat(cardNode.get("serverCardVersion").asText()).isEqualTo("1.0");
        assertThat(cardNode.get("serverInfo").get("name").asText()).isEqualTo("plugento-knowledge");
        assertThat(cardNode.get("transport").get("type").asText()).isEqualTo("streamable-http");
        assertThat(cardNode.get("transport").get("url").asText()).isEqualTo("http://127.0.0.1:" + port + "/api/v1/mcp");
        assertThat(cardNode.get("authentication").get("tokenPrefix").asText()).isEqualTo("pkb_");
        assertThat(cardNode.get("tools")).hasSize(4);
        assertThat(cardNode.get("trustLevel").asText()).isEqualTo("official");
        assertThat(Utils.stringify(cardNode)).doesNotContain("Authorization\":\"Bearer");
    }

    private HttpResponse<byte[]> download(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null, "application/json");
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, Object body, String token, String contentType)
            throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(20));
        if (token != null) {
            builder.header("Cookie", token);
        }
        if (body != null) {
            if (contentType != null) {
                builder.header("Content-Type", contentType);
            }
            builder.method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
