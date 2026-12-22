package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.Map;

/** 管理端 Webhook 事件触发器：外部 POST 带 token 即向绑定会话发起 Run。 */
public interface WebhookTriggerApi {

    record WebhookTriggerView(
            long id,
            String name,
            String tokenPrefix,
            long sessionId,
            String prompt,
            Integer rateLimitPerMinute,
            boolean enabled,
            long createdBy,
            Instant lastTriggeredAt,
            String lastError,
            Instant createdAt,
            Instant updatedAt) {}

    /**
     * rateLimitPerMinute 为 null 时创建=跟随平台设置、更新=保持原值；
     * usePlatformRateLimit=true 时清空单触发器覆盖，重新跟随平台设置。
     */
    record WebhookTriggerInput(String name, Long sessionId, String prompt, Boolean enabled,
            Integer rateLimitPerMinute, Boolean usePlatformRateLimit) {}

    record WebhookTriggerCreateResult(WebhookTriggerView trigger, String token) {}

    record WebhookTriggerRunResult(long runId, String status) {}

    PageResult<WebhookTriggerView> list(long workspaceId, PageQuery query);

    WebhookTriggerCreateResult create(long workspaceId, long userId, WebhookTriggerInput input);

    WebhookTriggerView update(long workspaceId, long id, WebhookTriggerInput input);

    void delete(long workspaceId, long id);

    /** 公开 Webhook 入口：按 bearer token 的原文哈希查找并触发绑定会话 Run。 */
    WebhookTriggerRunResult trigger(String token, Map<String, Object> payload);
}
