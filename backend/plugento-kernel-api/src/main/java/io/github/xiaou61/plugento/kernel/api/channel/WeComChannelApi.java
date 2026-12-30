package io.github.xiaou61.plugento.kernel.api.channel;

import java.time.Instant;
import java.util.List;

/** 企业微信双向渠道：管理端配置 + 公开回调（验签/解密/消息与模板卡片事件）。 */
public interface WeComChannelApi {

    record ChannelView(
            long id,
            String channelKey,
            String name,
            long providerId,
            Long defaultAgentProfileId,
            boolean enabled,
            boolean hasCallbackToken,
            boolean hasEncodingAesKey,
            Instant createdAt,
            Instant updatedAt,
            String botName,
            String groupTriggerPrefix,
            Long groupOwnerUserId) {}

    record ChannelInput(
            String channelKey,
            String name,
            Long providerId,
            Long defaultAgentProfileId,
            Boolean enabled,
            String callbackToken,
            String encodingAesKey,
            String botName,
            String groupTriggerPrefix,
            Long groupOwnerUserId) {}

    List<ChannelView> list(long workspaceId);

    ChannelView create(long workspaceId, long actorId, ChannelInput input);

    ChannelView update(long workspaceId, long id, ChannelInput input);

    void delete(long workspaceId, long id);

    /** GET 回调 URL 验证：校验签名并解密 echostr 返回明文。 */
    String verifyCallback(String channelKey, String msgSignature, String timestamp, String nonce, String echostr);

    /** POST 回调：验签、解密、去重并异步分发（消息事件/模板卡片按钮事件），返回应答串。 */
    String handleMessageCallback(String channelKey, String msgSignature, String timestamp, String nonce, String body);

    /** 主动推送文本给指定企业微信成员（定时汇报/告警等，不依赖入站回调上下文）；渠道不存在/停用/未启用或发送失败抛出异常。 */
    void pushText(long workspaceId, String channelKey, String externalUserId, String content);
}
