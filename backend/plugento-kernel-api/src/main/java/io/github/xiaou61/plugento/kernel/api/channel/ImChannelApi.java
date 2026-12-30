package io.github.xiaou61.plugento.kernel.api.channel;

import java.time.Instant;
import java.util.List;

/** 钉钉 / 飞书机器人双向渠道：管理端配置 + 公开回调（验签、解密、消息触发 Run、文本确认与澄清编号问答）。 */
public interface ImChannelApi {

    record ChannelView(
            long id,
            String channelType,
            String channelKey,
            String name,
            Long defaultAgentProfileId,
            boolean enabled,
            String appId,
            String apiBaseUrl,
            boolean hasSecret,
            Instant createdAt,
            Instant updatedAt,
            String botName,
            String groupTriggerPrefix,
            Long groupOwnerUserId) {}

    record ChannelInput(
            String channelType,
            String channelKey,
            String name,
            Long defaultAgentProfileId,
            Boolean enabled,
            String appId,
            String apiBaseUrl,
            String appSecret,
            String verificationToken,
            String encryptKey,
            String signingSecret,
            String botName,
            String groupTriggerPrefix,
            Long groupOwnerUserId) {}

    List<ChannelView> list(long workspaceId);

    ChannelView create(long workspaceId, long actorId, ChannelInput input);

    ChannelView update(long workspaceId, long id, ChannelInput input);

    void delete(long workspaceId, long id);

    /** 钉钉机器人回调：校验 timestamp/sign（配置了 signingSecret 时），去重并异步处理文本消息。 */
    String handleDingTalkCallback(String channelKey, String timestamp, String sign, String body);

    /** 飞书事件回调：支持 URL challenge、Encrypt Key 解密与 X-Lark-Signature 验签，返回 JSON 响应串。 */
    String handleFeishuCallback(String channelKey, String timestamp, String nonce, String signature, String body);

    /** 主动推送文本给指定外部用户（钉钉按已保存会话 Webhook；飞书按 appSecret 调开放平台接口）；失败抛出异常。 */
    void pushText(long workspaceId, String channelKey, String externalUserId, String content);
}
