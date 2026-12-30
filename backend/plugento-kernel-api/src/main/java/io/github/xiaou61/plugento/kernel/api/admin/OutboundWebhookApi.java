package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/** 出站 Webhook（ADR-0070）：事件订阅（run.completed / run.failed / run.cancelled）、HMAC 签名投递与重试记录。 */
public interface OutboundWebhookApi {

    record OutboundWebhookView(long id, String name, String url, List<String> events, boolean enabled,
            String secretPrefix, Instant createdAt, Instant updatedAt) {
        public OutboundWebhookView {
            events = events == null ? List.of() : List.copyOf(events);
        }
    }

    /** 更新时各字段可空（null = 保持原值）；events 非空列表时需全部在允许事件内。 */
    record OutboundWebhookInput(String name, String url, List<String> events, Boolean enabled) {}

    /** secret 明文仅在创建时返回一次，库内只存 SecretBox 密文与前缀。 */
    record OutboundWebhookCreated(OutboundWebhookView webhook, String secret) {}

    record DeliveryView(long id, long webhookId, String eventType, String eventId, String status, int attempts,
            Integer responseStatus, String lastError, Instant nextAttemptAt, Instant deliveredAt,
            Instant createdAt) {}

    PageResult<OutboundWebhookView> list(long workspaceId, PageQuery query);

    OutboundWebhookCreated create(long workspaceId, long actorId, OutboundWebhookInput input);

    OutboundWebhookView update(long workspaceId, long id, OutboundWebhookInput input);

    void delete(long workspaceId, long id);

    /** 入队一条测试事件（event=ping）并返回待投递记录；Webhook 停用时 400。 */
    DeliveryView test(long workspaceId, long id);

    PageResult<DeliveryView> listDeliveries(long workspaceId, long webhookId, PageQuery query);

    /** 事件入队：为订阅了该事件类型的启用 Webhook 各生成一条待投递记录。 */
    void enqueue(long workspaceId, String eventType, java.util.Map<String, Object> data);
}
