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
    /** rc.4 分支协作（ADR-0054）：所属主线会话、分叉事件点、分支状态（ACTIVE/MERGED）与采纳时间 */
    public Long parentSessionId;
    public Long baseEventId;
    public String branchStatus;
    public Instant mergedAt;
    /** rc.4 分支独立 Token 配额（单位 M，NULL/0 表示不限；ADR-0055）。 */
    public java.math.BigDecimal branchTokenLimitM;
    public Instant createdAt;
    public Instant updatedAt;
    /** 会话列表查询附带：所有者显示名、成员总数（含 Owner）、当前请求者角色 */
    public String ownerName;
    public Integer memberCount;
    public String myRole;
}
