package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.chat.ChatApi;
import io.github.xiaou61.plugento.kernel.api.chat.RunView;
import io.github.xiaou61.plugento.kernel.api.trigger.TriggerDispatchApi;
import java.util.List;
import org.springframework.stereotype.Service;

/** 触发统一派发：Webhook、定时任务、企业微信渠道都经由这里以创建者/映射用户身份发起 Run。 */
@Service
public class TriggerDispatchService implements TriggerDispatchApi {

    private final ChatApi chatApi;

    public TriggerDispatchService(ChatApi chatApi) {
        this.chatApi = chatApi;
    }

    @Override
    public RunView startRun(long workspaceId, long userId, long sessionId, String content, String source) {
        return chatApi.startRun(workspaceId, userId, sessionId, content, List.of(), null);
    }
}
