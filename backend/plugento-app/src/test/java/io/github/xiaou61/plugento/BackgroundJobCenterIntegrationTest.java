package io.github.xiaou61.plugento;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobApi;
import io.github.xiaou61.plugento.kernel.api.job.BackgroundJobHandler;
import io.github.xiaou61.plugento.kernel.application.BackgroundJobService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(BackgroundJobCenterIntegrationTest.TestJobConfig.class)
class BackgroundJobCenterIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final AtomicBoolean FAIL_MODE = new AtomicBoolean(false);

    @TestConfiguration
    static class TestJobConfig {
        @Bean
        BackgroundJobHandler testJobHandler() {
            return new BackgroundJobHandler() {
                @Override
                public String jobType() {
                    return "TEST_JOB";
                }

                @Override
                public void execute(Context context) {
                    if (FAIL_MODE.get() || (context.payloadJson() != null
                            && context.payloadJson().contains("fail"))) {
                        throw new IllegalStateException("mock failure");
                    }
                }
            };
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    BackgroundJobApi jobApi;

    @Autowired
    BackgroundJobService jobService;

    @Autowired
    PushDeliveryApi pushDeliveryApi;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @BeforeEach
    void setUp() {
        FAIL_MODE.set(false);
        cleanup();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM background_jobs WHERE workspace_id = 1 AND idempotency_key LIKE 'it-job-%'");
        jdbcTemplate.update("DELETE FROM push_deliveries WHERE workspace_id = 1 AND source_type = 'job-center-test'");
    }

    @Test
    @DisplayName("统一后台任务中心：幂等入队、失败退避、死信、手动重试成功与审计；聚合推送投递重投")
    void genericJobLifecycleAndSources() throws Exception {
        String admin = login();
        BackgroundJobApi.JobView queued = jobApi.enqueue(1L,
                new BackgroundJobApi.JobInput("TEST_JOB", "集成测试任务", "it-job-1", "{\"x\":1}", 2, null));
        assertThat(queued.key()).startsWith("job:");
        assertThat(queued.status()).isEqualTo("PENDING");
        BackgroundJobApi.JobView duplicate = jobApi.enqueue(1L,
                new BackgroundJobApi.JobInput("TEST_JOB", "重复入队", "it-job-1", "{}", 2, null));
        assertThat(duplicate.key()).isEqualTo(queued.key());
        long jobId = queued.sourceId();

        FAIL_MODE.set(true);
        jobService.executeDue(Instant.now(), 20);
        BackgroundJobApi.JobView firstFailure = jobApi.get(1L, queued.key());
        assertThat(firstFailure.status()).isEqualTo("PENDING");
        assertThat(firstFailure.attempts()).isEqualTo(1);
        assertThat(firstFailure.lastError()).contains("mock failure");
        assertThat(firstFailure.nextRetryAt()).isNotNull();
        assertThat(firstFailure.retryable()).isFalse();

        jobService.executeDue(firstFailure.nextRetryAt().plusSeconds(1), 20);
        BackgroundJobApi.JobView dead = jobApi.get(1L, queued.key());
        assertThat(dead.status()).isEqualTo("DEAD");
        assertThat(dead.attempts()).isEqualTo(2);
        assertThat(dead.retryable()).isTrue();

        JsonNode list = JSON.readTree(send("GET",
                "/api/v1/admin/jobs?source=job&status=DEAD&page=1&size=20", null, admin).body());
        assertThat(list.path("items").toString()).contains(queued.key());
        JsonNode summary = JSON.readTree(send("GET", "/api/v1/admin/jobs/summary", null, admin).body());
        assertThat(summary.path("dead").asLong()).isGreaterThanOrEqualTo(1);

        FAIL_MODE.set(false);
        HttpResponse<String> retried = send("POST",
                "/api/v1/admin/jobs/job/" + jobId + "/retry", Map.of(), admin);
        assertThat(retried.statusCode()).as(retried.body()).isEqualTo(200);
        JsonNode retriedBody = JSON.readTree(retried.body());
        assertThat(retriedBody.path("status").asText()).isEqualTo("PENDING");
        assertThat(retriedBody.path("attempts").asInt()).isZero();

        jobService.executeDue(Instant.now(), 20);
        HttpResponse<String> after = send("GET", "/api/v1/admin/jobs/job/" + jobId, null, admin);
        assertThat(after.statusCode()).as(after.body()).isEqualTo(200);
        assertThat(JSON.readTree(after.body()).path("status").asText()).isEqualTo("SUCCEEDED");

        JsonNode audit = JSON.readTree(send("GET",
                "/api/v1/admin/audit-logs?page=1&size=10&action=job.retry", null, admin).body());
        assertThat(audit.path("items").toString()).contains("job.retry").contains("background-job");

        // 推送投递聚合与手动重投
        PushDeliveryApi.PushDeliveryView failed = pushDeliveryApi.deliver(1L, "job-center-test", null,
                "email", "", "job-center-test@example.com", "hello");
        assertThat(failed.status()).isEqualTo("FAILED");
        JsonNode pushJobs = JSON.readTree(send("GET",
                "/api/v1/admin/jobs?source=push&status=DEAD&page=1&size=50", null, admin).body());
        String pushKey = "push:" + failed.id();
        assertThat(pushJobs.path("items").toString()).contains(pushKey);
        HttpResponse<String> pushRetry = send("POST",
                "/api/v1/admin/jobs/push/" + failed.id() + "/retry", Map.of(), admin);
        assertThat(pushRetry.statusCode()).as(pushRetry.body()).isEqualTo(200);
        assertThat(JSON.readTree(pushRetry.body()).path("key").asText()).isNotEqualTo(pushKey);

        // 其余来源参与聚合（默认关闭时返回空列表而不是报错）
        HttpResponse<String> scheduled = send("GET", "/api/v1/admin/jobs?source=scheduled&page=1&size=10",
                null, admin);
        assertThat(scheduled.statusCode()).as(scheduled.body()).isEqualTo(200);
        HttpResponse<String> eval = send("GET", "/api/v1/admin/jobs?source=eval&page=1&size=10", null, admin);
        assertThat(eval.statusCode()).as(eval.body()).isEqualTo(200);
        HttpResponse<String> workflow = send("GET", "/api/v1/admin/jobs?source=workflow&page=1&size=10",
                null, admin);
        assertThat(workflow.statusCode()).as(workflow.body()).isEqualTo(200);
        HttpResponse<String> badSource = send("GET", "/api/v1/admin/jobs?source=unknown", null, admin);
        assertThat(badSource.statusCode()).isEqualTo(400);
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
