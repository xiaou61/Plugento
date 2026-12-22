package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;

/** 会话事件流（用户/助手消息、思考、计划、工具调用/结果、通知、上下文边界），用于前端完整恢复会话。 */
public record SessionEventView(
        long id,
        Long runId,
        int seq,
        String type,
        String payload,
        Instant createdAt) {}
