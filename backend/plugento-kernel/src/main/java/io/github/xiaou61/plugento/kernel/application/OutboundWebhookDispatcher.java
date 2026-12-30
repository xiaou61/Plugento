package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookDeliveryRow;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookMapper;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookRow;
import io.github.xiaou61.plugento.kernel.security.OutboundUrlGuard;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 出站 Webhook 投递器（ADR-0070）：轮询到期 PENDING 投递，POST JSON 并附带 HMAC-SHA256 签名
 * （X-Plugento-Signature: sha256=hex(HMAC(secret, timestamp + "." + body))）；非 2xx 或网络失败按
 * 30s/60s/120s/240s 退避重试，最多 5 次后置 FAILED。不跟随重定向，响应体不落库。
 */
@Component
public class OutboundWebhookDispatcher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(OutboundWebhookDispatcher.class);
    static final int MAX_ATTEMPTS = 5;
    private static final int BATCH = 20;

    private final OutboundWebhookMapper mapper;
    private final SecretBox secretBox;
    private final OutboundUrlGuard urlGuard;
    private final HttpClient http;
    private final ScheduledExecutorService scheduler;

    public OutboundWebhookDispatcher(OutboundWebhookMapper mapper, SecretBox secretBox, OutboundUrlGuard urlGuard,
            @Value("${plugento.outbound-webhook.poll-interval-ms:5000}") long pollIntervalMs) {
        this.mapper = mapper;
        this.secretBox = secretBox;
        this.urlGuard = urlGuard;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        long interval = pollIntervalMs <= 0 ? 5000 : pollIntervalMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "outbound-webhook-dispatcher");
            thread.setDaemon(true);
            return thread;
        });
        this.scheduler.scheduleWithFixedDelay(this::dispatchSafely, interval, interval, TimeUnit.MILLISECONDS);
    }

    private void dispatchSafely() {
        try {
            deliverDue();
        } catch (RuntimeException e) {
            log.warn("出站 Webhook 轮询失败：{}", e.getMessage());
        }
    }

    /** 处理一批到期 PENDING 投递并返回本轮尝试条数（测试可直接调用以跳过轮询等待）。 */
    public int deliverDue() {
        List<OutboundWebhookDeliveryRow> due = mapper.listDue(Instant.now(), BATCH);
        int attempted = 0;
        for (OutboundWebhookDeliveryRow delivery : due) {
            attempted++;
            try {
                deliver(delivery);
            } catch (RuntimeException e) {
                log.warn("出站 Webhook 投递异常（delivery={}）：{}", delivery.id, e.getMessage());
                try {
                    markAttemptFailed(delivery, null, "投递异常：" + e.getMessage());
                } catch (RuntimeException ignored) {
                    // 数据库不可用时保持 PENDING 待下一轮
                }
            }
        }
        return attempted;
    }

    private void deliver(OutboundWebhookDeliveryRow delivery) {
        OutboundWebhookRow webhook = mapper.find(delivery.webhookId, delivery.workspaceId).orElse(null);
        if (webhook == null) {
            markFailed(delivery, "Webhook 已删除");
            return;
        }
        if (webhook.enabled == null || !webhook.enabled) {
            markFailed(delivery, "Webhook 已停用");
            return;
        }
        String url;
        try {
            url = urlGuard.validate(webhook.url);
        } catch (IllegalArgumentException e) {
            markFailed(delivery, e.getMessage());
            return;
        }
        String secret;
        try {
            secret = secretBox.decrypt(webhook.secretEnc);
        } catch (RuntimeException e) {
            markFailed(delivery, "Webhook 签名密钥不可用");
            return;
        }
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "Plugento-Outbound-Webhook/1")
                    .header("X-Plugento-Event", delivery.eventType)
                    .header("X-Plugento-Delivery", delivery.eventId)
                    .header("X-Plugento-Timestamp", timestamp)
                    .header("X-Plugento-Signature", "sha256=" + sign(secret, timestamp, delivery.payloadJson))
                    .POST(HttpRequest.BodyPublishers.ofString(delivery.payloadJson, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                markSuccess(delivery, status);
            } else {
                markAttemptFailed(delivery, status, "HTTP " + status);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            markAttemptFailed(delivery, null, "投递被中断");
        } catch (Exception e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            markAttemptFailed(delivery, null, "请求失败：" + message);
        }
    }

    /** HMAC-SHA256(secret, timestamp + "." + body) 的小写十六进制结果。 */
    public static String sign(String secret, String timestamp, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Webhook 签名失败", e);
        }
    }

    private void markSuccess(OutboundWebhookDeliveryRow delivery, int status) {
        Instant now = Instant.now();
        delivery.status = "SUCCESS";
        delivery.attempts = attemptCount(delivery) + 1;
        delivery.responseStatus = status;
        delivery.lastError = null;
        delivery.nextAttemptAt = null;
        delivery.deliveredAt = now;
        delivery.updatedAt = now;
        mapper.updateDelivery(delivery);
    }

    private void markAttemptFailed(OutboundWebhookDeliveryRow delivery, Integer status, String error) {
        Instant now = Instant.now();
        int attempts = attemptCount(delivery) + 1;
        delivery.attempts = attempts;
        delivery.responseStatus = status;
        delivery.lastError = truncate(error, 500);
        delivery.updatedAt = now;
        if (attempts >= MAX_ATTEMPTS) {
            delivery.status = "FAILED";
            delivery.nextAttemptAt = null;
        } else {
            delivery.status = "PENDING";
            long delaySeconds = Math.min(3600L, 30L << Math.min(attempts - 1, 7));
            delivery.nextAttemptAt = now.plusSeconds(delaySeconds);
        }
        mapper.updateDelivery(delivery);
    }

    private void markFailed(OutboundWebhookDeliveryRow delivery, String error) {
        Instant now = Instant.now();
        delivery.status = "FAILED";
        delivery.attempts = attemptCount(delivery) + 1;
        delivery.lastError = truncate(error, 500);
        delivery.nextAttemptAt = null;
        delivery.updatedAt = now;
        mapper.updateDelivery(delivery);
    }

    private static int attemptCount(OutboundWebhookDeliveryRow delivery) {
        return delivery.attempts == null ? 0 : delivery.attempts;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    @Override
    public void destroy() {
        scheduler.shutdownNow();
    }
}
