package io.github.xiaou61.plugento.kernel.api.workflow;

/**
 * IM 渠道内审批指令（ADR-0086）：{@code 同意 <runId> [意见]}、{@code 拒绝 <runId> [原因]}、
 * {@code 转交 <runId> <toUserId> [说明]}。仅匹配带运行编号的指令，避免与工具确认的「同意/拒绝」冲突。
 */
public record ApprovalCommand(Action action, long runId, Long toUserId, String comment) {

    public enum Action {
        APPROVE, REJECT, TRANSFER
    }

    public static ApprovalCommand parse(String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) {
            return null;
        }
        String[] parts = value.split("\\s+", 4);
        if (parts.length < 2) {
            return null;
        }
        Action action = switch (parts[0].toLowerCase(java.util.Locale.ROOT)) {
            case "同意", "通过", "approve" -> Action.APPROVE;
            case "拒绝", "reject" -> Action.REJECT;
            case "转交", "transfer" -> Action.TRANSFER;
            default -> null;
        };
        if (action == null) {
            return null;
        }
        long runId = parsePositive(parts[1]);
        if (runId <= 0) {
            return null;
        }
        if (action == Action.TRANSFER) {
            if (parts.length < 3) {
                return null;
            }
            long toUserId = parsePositive(parts[2]);
            if (toUserId <= 0) {
                return null;
            }
            String comment = parts.length >= 4 ? trimToNull(parts[3]) : null;
            return new ApprovalCommand(action, runId, toUserId, comment);
        }
        String comment = parts.length >= 3 ? trimToNull(parts[2]) : null;
        return new ApprovalCommand(action, runId, null, comment);
    }

    /** 审批待办通知文本（审批人收到后可直接在会话里回复指令）。 */
    public static String notifyText(String workflowName, long runId, String stepName) {
        return "待审批：【" + (workflowName == null ? "" : workflowName) + "】运行 #" + runId
                + " 步骤「" + (stepName == null ? "" : stepName) + "」\n"
                + "回复「同意 " + runId + "」或「拒绝 " + runId + " [意见]」；转交请回复「转交 " + runId + " <用户ID> [说明]」。";
    }

    private static long parsePositive(String token) {
        String raw = token.startsWith("#") ? token.substring(1) : token;
        try {
            long value = Long.parseLong(raw);
            return value > 0 ? value : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
