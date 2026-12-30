package io.github.xiaou61.plugento.workflow.application;

import io.github.xiaou61.plugento.account.api.AccountApi;
import io.github.xiaou61.plugento.kernel.api.admin.PushDeliveryApi;
import io.github.xiaou61.plugento.kernel.api.channel.ImChannelApi;
import io.github.xiaou61.plugento.kernel.api.channel.WeComChannelApi;
import io.github.xiaou61.plugento.kernel.api.workflow.ApprovalCommand;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 审批通知推送（ADR-0086）：解析审批人联系方式（邮箱取外部身份邮箱，IM 目标取对应渠道 provider 的外部 subject），
 * 通过 PushDeliveryApi 投递并落 push_deliveries（sourceType=workflow-approval）；任何失败只记录日志，不阻断审批主流程。
 */
@Component
public class WorkflowApprovalNotifier {

    private static final Logger log = LoggerFactory.getLogger(WorkflowApprovalNotifier.class);
    private static final List<String> IM_TYPES = List.of("wecom", "dingtalk", "feishu");

    private final AccountApi accountApi;
    private final ObjectProvider<PushDeliveryApi> pushApi;
    private final ObjectProvider<ImChannelApi> imChannelApi;
    private final ObjectProvider<WeComChannelApi> weComChannelApi;

    public WorkflowApprovalNotifier(AccountApi accountApi, ObjectProvider<PushDeliveryApi> pushApi,
            ObjectProvider<ImChannelApi> imChannelApi, ObjectProvider<WeComChannelApi> weComChannelApi) {
        this.accountApi = accountApi;
        this.pushApi = pushApi;
        this.imChannelApi = imChannelApi;
        this.weComChannelApi = weComChannelApi;
    }

    public void notifyApprovalPending(long workspaceId, long runId, String workflowName, String stepName,
            List<Long> approverIds, String notifyChannel) {
        try {
            List<Long> targets = approverIds == null || approverIds.isEmpty()
                    ? adminIds(workspaceId) : approverIds;
            pushToUsers(workspaceId, runId, targets, notifyChannel,
                    ApprovalCommand.notifyText(workflowName, runId, stepName));
        } catch (RuntimeException e) {
            log.warn("审批待办通知失败（run={}）：{}", runId, e.getMessage());
        }
    }

    public void notifyEscalationReminder(long workspaceId, long runId, String workflowName, String stepName,
            List<Long> escalateUserIds, List<Long> approverIds, String notifyChannel, int remainingMinutes) {
        try {
            List<Long> targets = escalateUserIds != null && !escalateUserIds.isEmpty()
                    ? escalateUserIds
                    : approverIds != null && !approverIds.isEmpty() ? approverIds : adminIds(workspaceId);
            String text = "【审批即将超时】工作流「" + safe(workflowName) + "」运行 #" + runId + " 步骤「"
                    + safe(stepName) + "」将在约 " + Math.max(1, remainingMinutes) + " 分钟后超时自动拒绝，请尽快处理。\n"
                    + ApprovalCommand.notifyText(workflowName, runId, stepName);
            pushToUsers(workspaceId, runId, targets, notifyChannel, text);
        } catch (RuntimeException e) {
            log.warn("审批超时前提醒发送失败（run={}）：{}", runId, e.getMessage());
        }
    }

    public void notifyTimedOut(long workspaceId, long runId, String workflowName, String stepName,
            List<Long> escalateUserIds, List<Long> approverIds, String notifyChannel) {
        try {
            LinkedHashSet<Long> merged = new LinkedHashSet<>();
            if (escalateUserIds != null) {
                merged.addAll(escalateUserIds);
            }
            if (approverIds != null) {
                merged.addAll(approverIds);
            }
            List<Long> targets = merged.isEmpty() ? adminIds(workspaceId) : List.copyOf(merged);
            String text = "【审批已超时】工作流「" + safe(workflowName) + "」运行 #" + runId + " 步骤「"
                    + safe(stepName) + "」超时未处理，已按超时自动拒绝。";
            pushToUsers(workspaceId, runId, targets, notifyChannel, text);
        } catch (RuntimeException e) {
            log.warn("审批超时通知发送失败（run={}）：{}", runId, e.getMessage());
        }
    }

    public void notifyTransfer(long workspaceId, long runId, String workflowName, String stepName, long toUserId,
            long fromUserId, String notifyChannel) {
        try {
            String text = "【待审批（转交）】工作流「" + safe(workflowName) + "」运行 #" + runId + " 步骤「"
                    + safe(stepName) + "」已由用户 #" + fromUserId + " 转交给你，请审批。\n"
                    + ApprovalCommand.notifyText(workflowName, runId, stepName);
            pushToUsers(workspaceId, runId, List.of(toUserId), notifyChannel, text);
        } catch (RuntimeException e) {
            log.warn("审批转交通知发送失败（run={}）：{}", runId, e.getMessage());
        }
    }

    private void pushToUsers(long workspaceId, long runId, List<Long> userIds, String notifyChannel, String text) {
        PushDeliveryApi push = pushApi.getIfAvailable();
        if (push == null || userIds == null || userIds.isEmpty()) {
            return;
        }
        String mode = normalizeChannel(notifyChannel);
        for (Long userId : new LinkedHashSet<>(userIds)) {
            if (userId == null || userId <= 0) {
                continue;
            }
            AccountApi.MemberContact contact;
            try {
                contact = accountApi.getMemberContact(workspaceId, userId);
            } catch (RuntimeException e) {
                log.debug("读取成员联系方式失败（user={}）：{}", userId, e.getMessage());
                continue;
            }
            if (mode == null) {
                boolean delivered = false;
                for (String type : IM_TYPES) {
                    if (deliverIm(push, workspaceId, runId, contact, type, text)) {
                        delivered = true;
                        break;
                    }
                }
                if (!delivered) {
                    deliverEmail(push, workspaceId, runId, contact, text);
                }
            } else if ("email".equals(mode)) {
                deliverEmail(push, workspaceId, runId, contact, text);
            } else {
                deliverIm(push, workspaceId, runId, contact, mode, text);
            }
        }
    }

    private boolean deliverIm(PushDeliveryApi push, long workspaceId, long runId, AccountApi.MemberContact contact,
            String type, String text) {
        String subject = null;
        for (AccountApi.ExternalIdentityView identity : contact.externalIdentities()) {
            if (type.equalsIgnoreCase(identity.providerKind()) && identity.subject() != null
                    && !identity.subject().isBlank()) {
                subject = identity.subject().trim();
                break;
            }
        }
        if (subject == null) {
            return false;
        }
        String channelKey = firstEnabledChannelKey(workspaceId, type);
        if (channelKey == null) {
            return false;
        }
        try {
            PushDeliveryApi.PushDeliveryView view = push.deliver(workspaceId, "workflow-approval", runId, type,
                    channelKey, subject, text);
            return view != null && "SUCCESS".equals(view.status());
        } catch (RuntimeException e) {
            log.debug("审批 IM 通知投递失败（type={}）：{}", type, e.getMessage());
            return false;
        }
    }

    private void deliverEmail(PushDeliveryApi push, long workspaceId, long runId, AccountApi.MemberContact contact,
            String text) {
        if (contact.email() == null || contact.email().isBlank()) {
            return;
        }
        try {
            push.deliver(workspaceId, "workflow-approval", runId, "email", "", contact.email().trim(), text);
        } catch (RuntimeException e) {
            log.debug("审批邮件通知投递失败（user={}）：{}", contact.userId(), e.getMessage());
        }
    }

    private String firstEnabledChannelKey(long workspaceId, String type) {
        try {
            if ("wecom".equals(type)) {
                WeComChannelApi api = weComChannelApi.getIfAvailable();
                if (api == null) {
                    return null;
                }
                for (WeComChannelApi.ChannelView channel : api.list(workspaceId)) {
                    if (channel.enabled()) {
                        return channel.channelKey();
                    }
                }
                return null;
            }
            ImChannelApi api = imChannelApi.getIfAvailable();
            if (api == null) {
                return null;
            }
            for (ImChannelApi.ChannelView channel : api.list(workspaceId)) {
                if (channel.enabled() && type.equalsIgnoreCase(channel.channelType())) {
                    return channel.channelKey();
                }
            }
        } catch (RuntimeException e) {
            log.debug("查询渠道列表失败（workspace={}）：{}", workspaceId, e.getMessage());
        }
        return null;
    }

    private List<Long> adminIds(long workspaceId) {
        try {
            List<Long> out = new ArrayList<>();
            for (AccountApi.MemberDetail member : accountApi.listMemberDetails(workspaceId)) {
                if ("ADMIN".equalsIgnoreCase(member.role()) && "ACTIVE".equalsIgnoreCase(member.status())) {
                    out.add(member.userId());
                }
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String normalizeChannel(String notifyChannel) {
        String value = notifyChannel == null ? "" : notifyChannel.trim().toLowerCase(Locale.ROOT);
        return value.isEmpty() || "auto".equals(value) ? null : value;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
