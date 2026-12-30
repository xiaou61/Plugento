package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.WebhookTriggerApi;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 公开 Webhook 事件入口：无 Cookie，凭 URL 中的 bearer token 触发配置好的会话 Run。 */
@RestController
@RequestMapping("/api/v1/triggers/webhook")
public class WebhookTriggerInboundController {

    /** 公开入口在解析 JSON 前限制原始请求体大小，避免未鉴权的大请求体占用内存/解析资源。 */
    static final int MAX_BODY_BYTES = 1024 * 1024;

    private final WebhookTriggerApi webhookTriggerApi;

    public WebhookTriggerInboundController(WebhookTriggerApi webhookTriggerApi) {
        this.webhookTriggerApi = webhookTriggerApi;
    }

    @AuditAction(action = "webhook-trigger.fire", description = "Webhook 触发器触发", targetType = "webhook-trigger")
    @PostMapping("/{token}")
    public WebhookTriggerApi.WebhookTriggerRunResult trigger(@PathVariable String token, HttpServletRequest request)
            throws IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("Webhook 请求体过大（上限 1MB）");
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (bytes.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("Webhook 请求体过大（上限 1MB）");
        }
        Map<String, Object> payload = parsePayload(bytes);
        return webhookTriggerApi.trigger(token, payload);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parsePayload(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            Object parsed = Utils.jsonMapper().readValue(bytes, Object.class);
            if (parsed == null) {
                return null;
            }
            if (parsed instanceof Map<?, ?> map) {
                return (Map<String, Object>) map;
            }
            throw new IllegalArgumentException("Webhook 请求体必须是 JSON 对象");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Webhook 请求体不是合法 JSON");
        }
    }
}
