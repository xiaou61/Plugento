package io.github.xiaou61.plugento.kernel.cluster;

import io.github.xiaou61.plugento.kernel.api.chat.SessionEventView;
import java.time.Instant;

/**
 * 多实例集群广播信封（rc.3，Redis Pub/Sub）：kind=event（新持久化事件）/ update（编辑撤回后的更新帧），
 * 时间字段用 ISO 字符串避免跨进程序列化依赖。
 */
public record ClusterEnvelope(String origin, long sessionId, String kind, Long eventId, Long runId, Integer seq,
        String type, String payload, String createdAt) {

    public static ClusterEnvelope ofEvent(String origin, long sessionId, String kind, SessionEventView view) {
        return new ClusterEnvelope(origin, sessionId, kind, view.id(), view.runId(), view.seq(), view.type(),
                view.payload(), view.createdAt() == null ? null : view.createdAt().toString());
    }

    public SessionEventView toEventView() {
        return new SessionEventView(eventId == null ? 0L : eventId, runId, seq == null ? 0 : seq, type, payload,
                createdAt == null ? null : Instant.parse(createdAt));
    }
}
