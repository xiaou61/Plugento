package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

public class RunRow {
    public Long id;
    public Long sessionId;
    public Long agentProfileId;
    public String agentKind;
    public Long externalRuntimeId;
    public Long harnessExtensionId;
    public String status;
    public String skillKey;
    /** rc.3：Run 发起人 user_id（个人记忆/工具上下文/用户配额按发起人；历史为空回退会话所有者）。 */
    public Long initiatorUserId;
    public String errorCode;
    public String errorMessage;
    public Integer promptTokens;
    public Integer completionTokens;
    public Instant startedAt;
    public Instant finishedAt;
    /** 管理端查询附带：该 Run 的反馈（UP/DOWN，无反馈为 null） */
    public String feedback;
}
