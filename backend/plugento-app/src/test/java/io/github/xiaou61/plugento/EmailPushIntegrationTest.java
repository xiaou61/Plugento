package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.xiaou61.plugento.kernel.application.PushDeliveryService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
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

/** 邮件推送通道与投递记录按来源过滤（ADR-0086）：未配置 SMTP 主机时记录 FAILED 与明确 lastError。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class EmailPushIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @LocalServerPort
    int port;

    @Autowired
    PushDeliveryService pushDeliveryService;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setup() {
        cleanup();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM push_deliveries WHERE workspace_id = 1");
    }

    @Test
    @DisplayName("邮件投递：未配置 SMTP → FAILED；按 sourceType/sourceId 过滤投递记录")
    void emailDeliveryAndSourceFilter() throws Exception {
        var failed = pushDeliveryService.deliver(1L, "workflow-approval", 77L, "email", "",
                "notify@example.com", "审批提醒测试内容");
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.channelType()).isEqualTo("email");
        assertThat(failed.target()).isEqualTo("notify@example.com");
        assertThat(failed.attempts()).isEqualTo(3);
        assertThat(failed.lastError()).contains("未配置 SMTP 主机");
        assertThatThrownBy(() -> pushDeliveryService.deliver(1L, "manual", null, "email", "", "bad-address", "x"))
                .isInstanceOf(IllegalArgumentException.class);

        String admin = login();
        HttpResponse<String> bySource = send("GET",
                "/api/v1/admin/push-deliveries?sourceType=workflow-approval&sourceId=77&page=1&size=10", admin);
        assertThat(bySource.statusCode()).as(bySource.body()).isEqualTo(200);
        JsonNode page = JSON.readTree(bySource.body());
        assertThat(page.path("total").asLong()).isEqualTo(1L);
        assertThat(page.path("items").get(0).path("status").asText()).isEqualTo("FAILED");
        assertThat(page.path("items").get(0).path("channelType").asText()).isEqualTo("email");
        HttpResponse<String> otherId = send("GET",
                "/api/v1/admin/push-deliveries?sourceType=workflow-approval&sourceId=78", admin);
        assertThat(JSON.readTree(otherId.body()).path("total").asLong()).isZero();
        HttpResponse<String> onlyType = send("GET",
                "/api/v1/admin/push-deliveries?sourceType=workflow-approval", admin);
        assertThat(JSON.readTree(onlyType.body()).path("total").asLong()).isEqualTo(1L);
        HttpResponse<String> otherType = send("GET",
                "/api/v1/admin/push-deliveries?sourceType=scheduled-task", admin);
        assertThat(JSON.readTree(otherType.body()).path("total").asLong()).isZero();
    }

    private String login() throws Exception {
        HttpResponse<String> login = send("POST", "/api/v1/auth/login",
                Map.of("username", "admin", "password", "plugento-dev"), null);
        assertThat(login.statusCode()).isEqualTo(200);
        return login.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
    }

    private HttpResponse<String> send(String method, String path, String cookie) throws Exception {
        return send(method, path, null, cookie);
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
