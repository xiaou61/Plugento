package io.github.xiaou61.plugento.kernel.api.chat;

import java.time.Instant;

/** 当前用户对某个 Run 的反馈；未反馈时 rating 与 updatedAt 为 null。 */
public record RunFeedbackView(long runId, String rating, Instant updatedAt) {}
