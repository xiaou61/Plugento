package io.github.xiaou61.plugento.workflow.application;

import java.util.ArrayList;
import java.util.List;

/** 审批步骤运行态（持久化到 workflow_run_steps.approval_json，ADR-0074）。 */
public class ApprovalState {

    /** 或签（任一审批人通过即通过，默认） / 会签（全部指定审批人通过）。 */
    public String mode = "ANY";
    public List<Long> approverUserIds = new ArrayList<>();
    public Integer timeoutMinutes;
    /** 当前待审批人；为空表示未指定审批人（任意 ADMIN 可审批）。转交会改这个列表。 */
    public List<Long> pendingApproverUserIds = new ArrayList<>();
    public List<Long> approvedUserIds = new ArrayList<>();
    public List<ApprovalRecord> records = new ArrayList<>();
    /** ADR-0086：进入待审批时是否推送通知（旧数据缺失视为开启，但仅在存在可用渠道与联系方式时实际发送）。 */
    public Boolean notifyOnCreate;
    /** ADR-0086：通知渠道 auto（默认）/email/wecom/dingtalk/feishu。 */
    public String notifyChannel;
    /** ADR-0086：超时前提醒对象与提前分钟数；escalationReminded 避免重复提醒。 */
    public List<Long> escalateUserIds = new ArrayList<>();
    public Integer escalateBeforeMinutes;
    public Boolean escalationReminded;

    public boolean isAllMode() {
        return "ALL".equals(mode) && !safePending().isEmpty();
    }

    public static class ApprovalRecord {
        public Long userId;
        public String action;
        public Long toUserId;
        public String comment;
        public String at;
    }

    public List<Long> safePending() {
        if (pendingApproverUserIds == null) {
            pendingApproverUserIds = new ArrayList<>();
        }
        return pendingApproverUserIds;
    }

    public List<Long> safeApproved() {
        if (approvedUserIds == null) {
            approvedUserIds = new ArrayList<>();
        }
        return approvedUserIds;
    }

    public List<Long> safeApprovers() {
        if (approverUserIds == null) {
            approverUserIds = new ArrayList<>();
        }
        return approverUserIds;
    }

    public List<Long> safeEscalate() {
        if (escalateUserIds == null) {
            escalateUserIds = new ArrayList<>();
        }
        return escalateUserIds;
    }

    public List<ApprovalRecord> safeRecords() {
        if (records == null) {
            records = new ArrayList<>();
        }
        return records;
    }

    public void addRecord(long userId, String action, Long toUserId, String comment, String at) {
        ApprovalRecord record = new ApprovalRecord();
        record.userId = userId;
        record.action = action;
        record.toUserId = toUserId;
        record.comment = comment;
        record.at = at;
        safeRecords().add(record);
    }
}
