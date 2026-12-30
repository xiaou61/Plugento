package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;

/** 主动推送投递记录（ADR-0081）：定时任务等来源推送到企业微信/钉钉/飞书渠道的结果、尝试次数与失败原因。 */
public interface PushDeliveryApi {

    record PushDeliveryView(long id, long workspaceId, String sourceType, Long sourceId, String channelType,
            String channelKey, String target, String content, String status, int attempts, String lastError,
            Instant createdAt, Instant updatedAt) {}

    PageResult<PushDeliveryView> list(long workspaceId, String status, String sourceType, Long sourceId,
            PageQuery query);

    default PageResult<PushDeliveryView> list(long workspaceId, String status, PageQuery query) {
        return list(workspaceId, status, null, null, query);
    }

    /** 手动重投：按原记录内容新建一条投递并返回新投递记录（来源与目标沿用原记录）；记录不存在 404。 */
    PushDeliveryView retry(long workspaceId, long id);

    /** 投递一条文本（wecom/dingtalk/feishu/email），始终落一条投递记录并返回最终结果；失败不抛出（记录 FAILED 与 lastError）。 */
    PushDeliveryView deliver(long workspaceId, String sourceType, Long sourceId, String channelType,
            String channelKey, String target, String content);
}
