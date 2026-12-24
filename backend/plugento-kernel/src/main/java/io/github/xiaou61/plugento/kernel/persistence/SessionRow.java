package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** MyBatis 行对象（用可变普通类，便于回填自增主键与按列名赋值）。 */
public class SessionRow {
    public Long id;
    public Long workspaceId;
    public Long userId;
    public Long agentProfileId;
    public String agentKind;
    public Long externalRuntimeId;
    public String title;
    public Long contextClearMessageId;
    /** rc.3：Agent 已听到的 CHAT_MESSAGE 最大事件 id（NULL 视为 0）。 */
    public Long chatHeardEventId;
    public Instant createdAt;
    public Instant updatedAt;
    /** 会话列表查询附带：所有者显示名、成员总数（含 Owner）、当前请求者角色 */
    public String ownerName;
    public Integer memberCount;
    public String myRole;
}
