package io.github.xiaou61.plugento.kernel.api.chat;

/** 会话成员角色量表（ADR-0034）：OWNER > EDITOR > PARTICIPANT > VIEWER。 */
public enum SessionRole {
    VIEWER(1),
    PARTICIPANT(2),
    EDITOR(3),
    OWNER(4);

    private final int rank;

    SessionRole(int rank) {
        this.rank = rank;
    }

    public boolean atLeast(SessionRole required) {
        return rank >= required.rank;
    }

    /** 解析存储的角色值，未知/空返回 null。 */
    public static SessionRole parse(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        return switch (stored.trim().toUpperCase(java.util.Locale.ROOT)) {
            case "VIEWER" -> VIEWER;
            case "PARTICIPANT" -> PARTICIPANT;
            case "EDITOR" -> EDITOR;
            case "OWNER" -> OWNER;
            default -> null;
        };
    }
}
