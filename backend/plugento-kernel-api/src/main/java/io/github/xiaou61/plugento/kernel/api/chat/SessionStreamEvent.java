package io.github.xiaou61.plugento.kernel.api.chat;

/**
 * 会话级 SSE 帧：type 为 {@code session.event}（id=sessionEventId，data=SessionEventView）、
 * {@code presence.updated}（id=null，data=SessionPresenceView）或 {@code closed}（服务端关闭连接）。
 */
public record SessionStreamEvent(String type, Long id, Object data) {

    public static final String TYPE_EVENT = "session.event";
    public static final String TYPE_PRESENCE = "presence.updated";
    public static final String TYPE_CLOSED = "closed";
}
