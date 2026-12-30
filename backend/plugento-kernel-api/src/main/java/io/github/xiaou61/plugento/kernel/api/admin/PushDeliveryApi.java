package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;

/** 主动推送投递记录（ADR-0079）：定时任务等来源推送到企业微信/钉钉/飞书渠道的结果、尝试次数与失败原因。 */
public interface PushDeliveryApi {

    record PushDeliveryView(long id, long workspaceId, String sourceType, Long sourceId, String channelType,
            String channelKey, String target, String content, String status, int attempts, String lastError,
            Instant createdAt, Instant updatedAt) {}

    PageResult<PushDeliveryView> list(long workspaceId, String status, PageQuery query);
}
