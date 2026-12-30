package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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
class AuditExportIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEST_ACTION = "export.test.action";
    private static final String INSERT_AUDIT = "INSERT INTO audit_logs (workspace_id, actor_id, actor_username, "
            + "actor_display_name, actor_role, action, description, http_method, path, request_json, changes_json, "
            + "target_type, target_id, status_code, success, error_message, ip, user_agent, created_at) VALUES "
            + "(?, 1, 'export_actor_x', '导出测试员', 'ADMIN', ?, ?, 'POST', '/api/v1/export-test', ?, ?, "
            + "'export-target', '42', ?, ?, ?, '127.0.0.1', 'export-agent', ";

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Test
    @DisplayName("审计日志导出：条件筛选、CSV 转义与防公式注入、JSON 与条数上限、脱敏不变、导出留痕与权限")
    void auditExportFlow() throws Exception {
        String admin = login("admin", "plugento-dev");
        long memberId = -1;
        try {
            jdbcTemplate.update("DELETE FROM audit_logs WHERE action = ?", TEST_ACTION);
            jdbcTemplate.update(INSERT_AUDIT + "NOW(3))", 1L, TEST_ACTION, "导出筛选测试最近",
                    "{\"note\":\"ok\"}", "{\"k\":\"v,1\"}", 200, true, null);
            jdbcTemplate.update(INSERT_AUDIT + "DATE_SUB(NOW(3), INTERVAL 2 HOUR))", 1L, TEST_ACTION, "=1+1",
                    null, null, 200, true, null);
            jdbcTemplate.update(INSERT_AUDIT + "NOW(3))", 1L, TEST_ACTION, "导出筛选测试失败",
                    null, null, 500, false, "boom");
            jdbcTemplate.update(INSERT_AUDIT + "NOW(3))", 2L, TEST_ACTION, "其他工作区导出测试",
                    null, null, 200, true, null);

            // 默认 XLSX：表头 18 列、筛选命中 3 行、全部按字符串单元格写入（=1+1 不成为公式）
            HttpResponse<byte[]> xlsx = getBytes("/api/v1/admin/audit-logs/export?action=" + TEST_ACTION
                    + "&targetType=export-target&targetId=42&actor=export_actor_x", admin);
            assertThat(xlsx.statusCode()).isEqualTo(200);
            assertThat(xlsx.headers().firstValue("Content-Type").orElse("")).contains("spreadsheetml.sheet");
            assertThat(xlsx.headers().firstValue("Content-Disposition").orElse(""))
                    .contains("attachment").contains(".xlsx");
            try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx.body()))) {
                Sheet sheet = workbook.getSheetAt(0);
                assertThat(sheet.getRow(0).getCell(0).getStringCellValue()).isEqualTo("id");
                assertThat(sheet.getRow(0).getCell(17).getStringCellValue()).isEqualTo("userAgent");
                assertThat(sheet.getLastRowNum()).isEqualTo(3);
                assertThat(sheet.getRow(1).getCell(6).getStringCellValue()).isEqualTo("导出筛选测试失败");
                assertThat(sheet.getRow(2).getCell(6).getStringCellValue()).isEqualTo("=1+1");
                assertThat(sheet.getRow(2).getCell(6).getCellType()).isEqualTo(CellType.STRING);
                assertThat(sheet.getRow(3).getCell(6).getStringCellValue()).isEqualTo("导出筛选测试最近");
            }

            // CSV：BOM、Content-Disposition、资源/操作者筛选、字段转义、工作区隔离、id 倒序
            HttpResponse<byte[]> csv = getBytes("/api/v1/admin/audit-logs/export?format=csv&action=" + TEST_ACTION
                    + "&targetType=export-target&targetId=42&actor=export_actor_x", admin);
            assertThat(csv.statusCode()).as(new String(csv.body(), StandardCharsets.UTF_8)).isEqualTo(200);
            assertThat(csv.headers().firstValue("Content-Type").orElse("")).contains("text/csv");
            assertThat(csv.headers().firstValue("Content-Disposition").orElse(""))
                    .contains("attachment").contains(".csv");
            String text = new String(csv.body(), StandardCharsets.UTF_8);
            assertThat(text).startsWith("\uFEFFid,createdAt,actorUsername,actorDisplayName,actorRole,action,");
            assertThat(text).contains("导出筛选测试最近").contains("导出筛选测试失败").contains("'=1+1")
                    .doesNotContain("其他工作区导出测试");
            assertThat(text).contains("\"{\"\"k\"\":\"\"v,1\"\"}\"");
            assertThat(text.indexOf("导出筛选测试失败")).isLessThan(text.indexOf("导出筛选测试最近"));

            // 时间筛选（ISO-8601 时刻）：最近 1 小时内不含 2 小时前的公式行；日期格式 from=yyyy-MM-dd 生效
            String fromIso = enc(Instant.now().minusSeconds(3600).toString());
            String toIso = enc(Instant.now().plusSeconds(60).toString());
            String recentOnly = body("/api/v1/admin/audit-logs/export?format=csv&action=" + TEST_ACTION + "&from=" + fromIso
                    + "&to=" + toIso, admin);
            assertThat(recentOnly).contains("导出筛选测试最近").doesNotContain("'=1+1");
            String dateFrom = body("/api/v1/admin/audit-logs/export?format=csv&action=" + TEST_ACTION + "&from=2020-01-01", admin);
            assertThat(dateFrom).contains("'=1+1").contains("导出筛选测试最近");

            // success / keyword 过滤
            String failedOnly = body("/api/v1/admin/audit-logs/export?format=csv&action=" + TEST_ACTION + "&success=false", admin);
            assertThat(failedOnly).contains("导出筛选测试失败").doesNotContain("导出筛选测试最近");
            String keywordOnly = body("/api/v1/admin/audit-logs/export?format=csv&action=" + TEST_ACTION + "&keyword="
                    + enc("最近"), admin);
            assertThat(keywordOnly).contains("导出筛选测试最近").doesNotContain("导出筛选测试失败");

            // JSON 格式与 limit 上限
            HttpResponse<byte[]> jsonResp = getBytes(
                    "/api/v1/admin/audit-logs/export?action=" + TEST_ACTION + "&format=json&limit=1", admin);
            assertThat(jsonResp.statusCode()).isEqualTo(200);
            assertThat(jsonResp.headers().firstValue("Content-Type").orElse("")).contains("application/json");
            assertThat(jsonResp.headers().firstValue("Content-Disposition").orElse("")).contains(".json");
            JsonNode arr = JSON.readTree(new String(jsonResp.body(), StandardCharsets.UTF_8));
            assertThat(arr.isArray()).isTrue();
            assertThat(arr.size()).isEqualTo(1);
            assertThat(arr.get(0).path("action").asText()).isEqualTo(TEST_ACTION);
            assertThat(arr.get(0).path("targetType").asText()).isEqualTo("export-target");

            // 参数校验
            assertThat(get("/api/v1/admin/audit-logs/export?format=xml", admin).statusCode()).isEqualTo(400);
            assertThat(get("/api/v1/admin/audit-logs/export?from=not-a-date", admin).statusCode()).isEqualTo(400);
            assertThat(get("/api/v1/admin/audit-logs/export?from=2026-12-30T00:00:00Z&to=2026-12-29T00:00:00Z",
                    admin).statusCode()).isEqualTo(400);
            assertThat(get("/api/v1/admin/audit-logs/export?limit=0", admin).statusCode()).isEqualTo(400);

            // 真实业务审计导出：脱敏字段不出现明文口令
            String username = "export_m_" + System.nanoTime();
            String password = "ExportSecret#2026";
            HttpResponse<String> memberResp = postJson("/api/v1/members", Map.of("username", username,
                    "password", password, "displayName", "导出成员", "role", "MEMBER"), admin);
            assertThat(memberResp.statusCode()).as(memberResp.body()).isEqualTo(200);
            memberId = JSON.readTree(memberResp.body()).path("id").asLong();
            String memberExport = body("/api/v1/admin/audit-logs/export?format=csv&action=member.create&limit=1",
                    admin);
            assertThat(memberExport).contains("member.create").contains("******").contains("导出成员")
                    .doesNotContain(password);

            // 非 ADMIN 不能导出；导出行为本身写入 audit.export 审计
            String memberCookie = login(username, password);
            assertThat(get("/api/v1/admin/audit-logs/export", memberCookie).statusCode()).isEqualTo(403);
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                Long count = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM audit_logs WHERE action = 'audit.export' AND success = 1", Long.class);
                if (count != null && count > 0) {
                    break;
                }
                Thread.sleep(100);
            }
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM audit_logs WHERE action = 'audit.export' AND success = 1", Long.class))
                    .isGreaterThanOrEqualTo(1);
        } finally {
            jdbcTemplate.update("DELETE FROM audit_logs WHERE action = ?", TEST_ACTION);
            if (memberId > 0) {
                delete("/api/v1/members/" + memberId, admin);
            }
        }
    }

    private String body(String path, String token) throws Exception {
        HttpResponse<byte[]> resp = getBytes(path, token);
        assertThat(resp.statusCode()).as(new String(resp.body(), StandardCharsets.UTF_8)).isEqualTo(200);
        return new String(resp.body(), StandardCharsets.UTF_8);
    }

    private HttpResponse<byte[]> getBytes(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20)).GET();
        if (token != null) {
            builder.header("Cookie", token);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String login(String username, String password) throws Exception {
        HttpResponse<String> login = postJson("/api/v1/auth/login",
                Map.of("username", username, "password", password), null);
        assertThat(login.statusCode()).as(login.body()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> postJson(String path, Object body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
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

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
