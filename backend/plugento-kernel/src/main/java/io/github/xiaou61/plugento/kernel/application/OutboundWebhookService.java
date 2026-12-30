package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.admin.OutboundWebhookApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.event.RunTerminalEvent;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookDeliveryRow;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookMapper;
import io.github.xiaou61.plugento.kernel.persistence.OutboundWebhookRow;
import io.github.xiaou61.plugento.kernel.security.OutboundUrlGuard;
import io.github.xiaou61.plugento.kernel.security.SecretBox;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** 出站 Webhook（ADR-0070）：事件订阅管理 + 事件入队（待投递记录由 OutboundWebhookDispatcher 签名发送与重试）。 */
@Service
public class OutboundWebhookService implements OutboundWebhookApi {

    private static final Logger log = LoggerFactory.getLogger(OutboundWebhookService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final List<String> ALLOWED_EVENTS = List.of("run.completed", "run.failed", "run.cancelled");
    private static final String TEST_EVENT = "ping";

    private final OutboundWebhookMapper mapper;
    private final SecretBox secretBox;
    private final OutboundUrlGuard urlGuard;

    public OutboundWebhookService(OutboundWebhookMapper mapper, SecretBox secretBox, OutboundUrlGuard urlGuard) {
        this.mapper = mapper;
        this.secretBox = secretBox;
        this.urlGuard = urlGuard;
    }

    @Override
    public PageResult<OutboundWebhookView> list(long workspaceId, PageQuery query) {
        List<OutboundWebhookView> items = mapper.listByWorkspace(workspaceId).stream().map(this::toView).toList();
        return PageResult.slice(items, query);
    }

    @Override
    @Transactional
    public OutboundWebhookCreated create(long workspaceId, long actorId, OutboundWebhookInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String name = requireText(input.name(), "name", 100);
        String url = urlGuard.validate(input.url());
        List<String> events = normalizeEvents(input.events());
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String secret = "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Instant now = Instant.now();
        OutboundWebhookRow row = new OutboundWebhookRow();
        row.workspaceId = workspaceId;
        row.name = name;
        row.url = url;
        row.secretEnc = secretBox.encrypt(secret);
        row.secretPrefix = secret.substring(0, Math.min(10, secret.length()));
        row.eventsJson = Json.stringify(events);
        row.enabled = input.enabled() == null || input.enabled();
        row.createdBy = actorId;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        AuditChanges.record("outbound_webhook", null, snapshot(row));
        return new OutboundWebhookCreated(toView(row), secret);
    }

    @Override
    @Transactional
    public OutboundWebhookView update(long workspaceId, long id, OutboundWebhookInput input) {
        OutboundWebhookRow row = requireWebhook(workspaceId, id);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Map<String, Object> before = snapshot(row);
        if (input.name() != null) {
            row.name = requireText(input.name(), "name", 100);
        }
        if (input.url() != null) {
            row.url = urlGuard.validate(input.url());
        }
        if (input.events() != null) {
            row.eventsJson = Json.stringify(normalizeEvents(input.events()));
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        row.updatedAt = Instant.now();
        mapper.update(row);
        AuditChanges.record("outbound_webhook", before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        OutboundWebhookRow row = requireWebhook(workspaceId, id);
        mapper.delete(id, workspaceId);
        mapper.deleteDeliveriesByWebhook(workspaceId, id);
        AuditChanges.record("outbound_webhook", snapshot(row), null);
    }

    @Override
    public DeliveryView test(long workspaceId, long id) {
        OutboundWebhookRow row = requireWebhook(workspaceId, id);
        if (row.enabled == null || !row.enabled) {
            throw new IllegalArgumentException("Webhook 已停用，请先启用");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("webhookId", id);
        data.put("name", row.name);
        data.put("message", "Plugento 出站 Webhook 测试事件");
        return toDeliveryView(insertDelivery(row, TEST_EVENT, data));
    }

    @Override
    public PageResult<DeliveryView> listDeliveries(long workspaceId, long webhookId, PageQuery query) {
        requireWebhook(workspaceId, webhookId);
        PageQuery pageQuery = query == null ? new PageQuery(1, 10) : query;
        List<DeliveryView> items = mapper
                .listDeliveries(workspaceId, webhookId, pageQuery.size(), pageQuery.offset())
                .stream().map(this::toDeliveryView).toList();
        long total = mapper.countDeliveries(workspaceId, webhookId);
        return PageResult.of(items, total, pageQuery);
    }

    @Override
    public void enqueue(long workspaceId, String eventType, Map<String, Object> data) {
        if (eventType == null || !ALLOWED_EVENTS.contains(eventType)) {
            return;
        }
        for (OutboundWebhookRow hook : mapper.listEnabledByWorkspace(workspaceId)) {
            if (!parseEvents(hook.eventsJson).contains(eventType)) {
                continue;
            }
            try {
                insertDelivery(hook, eventType, data);
            } catch (RuntimeException e) {
                log.warn("出站 Webhook 入队失败（webhook={}, event={}）：{}", hook.id, eventType, e.getMessage());
            }
        }
    }

    /** Run 到达终态时入队出站事件；任何异常只记日志，不影响 Run 收尾。 */
    @EventListener
    public void onRunTerminal(RunTerminalEvent event) {
        try {
            String type = switch (event.status() == null ? "" : event.status()) {
                case "COMPLETED" -> "run.completed";
                case "FAILED" -> "run.failed";
                case "CANCELLED" -> "run.cancelled";
                default -> null;
            };
            if (type == null) {
                return;
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("runId", event.runId());
            data.put("sessionId", event.sessionId());
            data.put("status", event.status());
            if (event.errorCode() != null) {
                data.put("errorCode", event.errorCode());
            }
            enqueue(event.workspaceId(), type, data);
        } catch (RuntimeException e) {
            log.warn("出站 Webhook 事件处理失败（run={}）：{}", event.runId(), e.getMessage());
        }
    }

    private OutboundWebhookDeliveryRow insertDelivery(OutboundWebhookRow hook, String eventType,
            Map<String, Object> data) {
        Instant now = Instant.now();
        String eventId = UUID.randomUUID().toString();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("event", eventType);
        payload.put("occurredAt", now.toString());
        payload.put("workspaceId", hook.workspaceId);
        payload.put("data", data == null ? Map.of() : data);
        OutboundWebhookDeliveryRow delivery = new OutboundWebhookDeliveryRow();
        delivery.workspaceId = hook.workspaceId;
        delivery.webhookId = hook.id;
        delivery.eventType = eventType;
        delivery.eventId = eventId;
        delivery.payloadJson = Json.stringify(payload);
        delivery.status = "PENDING";
        delivery.attempts = 0;
        delivery.nextAttemptAt = now;
        delivery.createdAt = now;
        delivery.updatedAt = now;
        mapper.insertDelivery(delivery);
        return delivery;
    }

    private OutboundWebhookRow requireWebhook(long workspaceId, long id) {
        return mapper.find(id, workspaceId).orElseThrow(() -> new NotFoundException("出站 Webhook 不存在：" + id));
    }

    private static String requireText(String value, String field, int maxLength) {
        String text = value == null ? "" : value.trim();
        if (text.isEmpty() || text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 不能为空且不超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static List<String> normalizeEvents(List<String> events) {
        if (events == null || events.isEmpty()) {
            throw new IllegalArgumentException("events 不能为空（支持：" + String.join(" / ", ALLOWED_EVENTS) + "）");
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String event : events) {
            String value = event == null ? "" : event.trim();
            if (!ALLOWED_EVENTS.contains(value)) {
                throw new IllegalArgumentException("不支持的事件类型：" + value + "（支持："
                        + String.join(" / ", ALLOWED_EVENTS) + "）");
            }
            out.add(value);
        }
        return List.copyOf(out);
    }

    private static List<String> parseEvents(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode node = Json.mapper().readTree(json);
            if (node == null || !node.isArray()) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (JsonNode item : node) {
                out.add(item.asText());
            }
            return out;
        } catch (Exception e) {
            return List.of();
        }
    }

    private OutboundWebhookView toView(OutboundWebhookRow row) {
        return new OutboundWebhookView(row.id, row.name, row.url, parseEvents(row.eventsJson),
                row.enabled == null || row.enabled, row.secretPrefix, row.createdAt, row.updatedAt);
    }

    private DeliveryView toDeliveryView(OutboundWebhookDeliveryRow row) {
        return new DeliveryView(row.id, row.webhookId, row.eventType, row.eventId, row.status,
                row.attempts == null ? 0 : row.attempts, row.responseStatus, row.lastError, row.nextAttemptAt,
                row.deliveredAt, row.createdAt);
    }

    private static Map<String, Object> snapshot(OutboundWebhookRow row) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("name", row.name);
        snap.put("url", row.url);
        snap.put("events", parseEvents(row.eventsJson));
        snap.put("enabled", row.enabled == null || row.enabled);
        snap.put("secretPrefix", row.secretPrefix);
        return snap;
    }
}
