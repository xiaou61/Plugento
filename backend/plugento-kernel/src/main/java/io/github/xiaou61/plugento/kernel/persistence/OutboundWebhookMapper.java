package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface OutboundWebhookMapper {

    String COLS = "id, workspace_id, name, url, secret_enc, secret_prefix, events_json, enabled, created_by, "
            + "created_at, updated_at";

    String DELIVERY_COLS = "id, workspace_id, webhook_id, event_type, event_id, payload_json, status, attempts, "
            + "response_status, last_error, next_attempt_at, delivered_at, created_at, updated_at";

    @Select("SELECT " + COLS + " FROM outbound_webhooks WHERE workspace_id = #{workspaceId} ORDER BY id DESC")
    List<OutboundWebhookRow> listByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM outbound_webhooks WHERE workspace_id = #{workspaceId} AND enabled = TRUE "
            + "ORDER BY id ASC")
    List<OutboundWebhookRow> listEnabledByWorkspace(@Param("workspaceId") long workspaceId);

    @Select("SELECT " + COLS + " FROM outbound_webhooks WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<OutboundWebhookRow> find(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO outbound_webhooks (workspace_id, name, url, secret_enc, secret_prefix, events_json, enabled,
                                           created_by, created_at, updated_at)
            VALUES (#{workspaceId}, #{name}, #{url}, #{secretEnc}, #{secretPrefix}, #{eventsJson}, #{enabled},
                    #{createdBy}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(OutboundWebhookRow row);

    @Update("""
            UPDATE outbound_webhooks SET name = #{name}, url = #{url}, events_json = #{eventsJson},
                   enabled = #{enabled}, updated_at = #{updatedAt}
            WHERE id = #{id} AND workspace_id = #{workspaceId}
            """)
    int update(OutboundWebhookRow row);

    @Delete("DELETE FROM outbound_webhooks WHERE id = #{id} AND workspace_id = #{workspaceId}")
    int delete(@Param("id") long id, @Param("workspaceId") long workspaceId);

    @Insert("""
            INSERT INTO outbound_webhook_deliveries (workspace_id, webhook_id, event_type, event_id, payload_json,
                                                     status, attempts, next_attempt_at, created_at, updated_at)
            VALUES (#{workspaceId}, #{webhookId}, #{eventType}, #{eventId}, #{payloadJson}, #{status}, #{attempts},
                    #{nextAttemptAt}, #{createdAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insertDelivery(OutboundWebhookDeliveryRow row);

    @Select("SELECT " + DELIVERY_COLS + " FROM outbound_webhook_deliveries WHERE status = 'PENDING' "
            + "AND next_attempt_at IS NOT NULL AND next_attempt_at <= #{now} ORDER BY id ASC LIMIT #{limit}")
    List<OutboundWebhookDeliveryRow> listDue(@Param("now") Instant now, @Param("limit") int limit);

    @Select("SELECT " + DELIVERY_COLS + " FROM outbound_webhook_deliveries "
            + "WHERE workspace_id = #{workspaceId} AND webhook_id = #{webhookId} ORDER BY id DESC "
            + "LIMIT #{limit} OFFSET #{offset}")
    List<OutboundWebhookDeliveryRow> listDeliveries(@Param("workspaceId") long workspaceId,
            @Param("webhookId") long webhookId, @Param("limit") int limit, @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM outbound_webhook_deliveries WHERE workspace_id = #{workspaceId} "
            + "AND webhook_id = #{webhookId}")
    long countDeliveries(@Param("workspaceId") long workspaceId, @Param("webhookId") long webhookId);

    @Update("""
            UPDATE outbound_webhook_deliveries SET status = #{status}, attempts = #{attempts},
                   response_status = #{responseStatus}, last_error = #{lastError},
                   next_attempt_at = #{nextAttemptAt}, delivered_at = #{deliveredAt}, updated_at = #{updatedAt}
            WHERE id = #{id}
            """)
    int updateDelivery(OutboundWebhookDeliveryRow row);

    @Delete("DELETE FROM outbound_webhook_deliveries WHERE workspace_id = #{workspaceId} AND webhook_id = #{webhookId}")
    int deleteDeliveriesByWebhook(@Param("workspaceId") long workspaceId, @Param("webhookId") long webhookId);

    /** 任务中心（ADR-0091）：本工作区最近投递记录。 */
    @Select("SELECT " + DELIVERY_COLS + " FROM outbound_webhook_deliveries "
            + "WHERE workspace_id = #{workspaceId} ORDER BY id DESC LIMIT #{limit}")
    List<OutboundWebhookDeliveryRow> listRecentDeliveries(@Param("workspaceId") long workspaceId,
            @Param("limit") int limit);

    @Select("SELECT " + DELIVERY_COLS + " FROM outbound_webhook_deliveries "
            + "WHERE id = #{id} AND workspace_id = #{workspaceId}")
    Optional<OutboundWebhookDeliveryRow> findDelivery(@Param("id") long id,
            @Param("workspaceId") long workspaceId);
}
