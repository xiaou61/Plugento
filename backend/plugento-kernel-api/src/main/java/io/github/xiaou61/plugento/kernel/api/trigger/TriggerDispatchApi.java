package io.github.xiaou61.plugento.kernel.api.trigger;

import io.github.xiaou61.plugento.kernel.api.chat.RunView;

/** 非手工触发（Webhook / 定时任务 / 企业微信等）统一向绑定会话派发 Run 的端口。 */
public interface TriggerDispatchApi {

    RunView startRun(long workspaceId, long userId, long sessionId, String content, String source);
}
