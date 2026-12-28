package io.github.xiaou61.plugento.kernel.persistence;

import java.time.Instant;

/** Run 访问校验单次查询的行对象：Run 基本信息 + 所属会话所有者/工作区 + 当前用户成员角色。 */
public class RunAccessRow {
    public Long id;
    public Long sessionId;
    public Long agentProfileId;
    public String agentKind;
    public Long externalRuntimeId;
    public Long harnessExtensionId;
    public String status;
    public String skillKey;
    public Long initiatorUserId;
    public String errorCode;
    public String errorMessage;
    public Integer promptTokens;
    public Integer completionTokens;
    public Instant startedAt;
    public Instant finishedAt;
    public Long sessionOwnerId;
    public Long sessionWorkspaceId;
    public String memberRole;
}
