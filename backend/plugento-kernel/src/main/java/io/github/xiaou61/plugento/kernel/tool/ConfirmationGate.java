package io.github.xiaou61.plugento.kernel.tool;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 工具人工确认的等待/答复登记处。Harness 的虚拟线程在这里阻塞等待，
 * 由 Web 的确认接口完成 future；取消 Run 时所有等待中的确认一律拒绝。
 * 键为 runId + stepId：stepId 是单 Run 内递增序号，多个 Run 可能同时等待同一个序号。
 * 高风险双人确认（ADR-0105）分两段等待：第二段 await 传入 excludedUserId（第一位审批人），
 * 同一用户再次答复不会被接受。
 */
@Component
public class ConfirmationGate {

    private record Pending(long runId, long stepId, int stage, String toolName, String argumentsJson,
            Long excludedUserId, CompletableFuture<Boolean> future) {}

    /** 一次答复的结果：found=找到等待项；resolved=本次答复已结束等待；approved=结果；approverUserId=答复人。 */
    public record Decision(boolean found, boolean resolved, boolean approved, Long approverUserId) {}

    private final Map<String, Pending> pendingByKey = new ConcurrentHashMap<>();
    private final Map<String, Long> lastApproverByKey = new ConcurrentHashMap<>();

    private static String key(long runId, long stepId) {
        return runId + ":" + stepId;
    }

    public CompletableFuture<Boolean> await(long runId, long stepId, String toolName, String argumentsJson) {
        return await(runId, stepId, 1, toolName, argumentsJson, null);
    }

    public CompletableFuture<Boolean> await(long runId, long stepId, int stage, String toolName,
            String argumentsJson, Long excludedUserId) {
        CompletableFuture<Boolean> future = new CompletableFuture<>();
        Pending pending = new Pending(runId, stepId, stage, toolName, argumentsJson, excludedUserId, future);
        pendingByKey.compute(key(runId, stepId), (k, previous) -> {
            if (previous != null) {
                previous.future().complete(false);
            }
            return pending;
        });
        return future;
    }

    /**
     * 答复一次确认（带答复人身份）：找不到等待项（已处理 / 不存在）返回 found=false；
     * 双人确认第二段由第一位审批人重复答复时返回 found=true、resolved=false（等待项保持）。
     */
    public Decision decide(long runId, long stepId, long userId, boolean approve) {
        String key = key(runId, stepId);
        Pending pending = pendingByKey.get(key);
        if (pending == null || pending.runId() != runId) {
            return new Decision(false, false, false, null);
        }
        if (approve && pending.excludedUserId() != null && pending.excludedUserId() == userId) {
            return new Decision(true, false, false, null);
        }
        if (pendingByKey.remove(key, pending)) {
            if (approve && userId > 0) {
                lastApproverByKey.put(key, userId);
            }
            pending.future().complete(approve);
            return new Decision(true, true, approve, userId);
        }
        return new Decision(false, false, false, null);
    }

    /** 兼容无身份调用（匿名答复人 0）：返回是否找到并处理了等待项。 */
    public boolean decide(long runId, long stepId, boolean approve) {
        return decide(runId, stepId, 0L, approve).resolved();
    }

    /** 第一段确认的审批人（双人确认第二段排除该用户与事件展示用）。 */
    public Long lastApproverUserId(long runId, long stepId) {
        return lastApproverByKey.get(key(runId, stepId));
    }

    public void rejectAllForRun(long runId) {
        String prefix = runId + ":";
        for (Pending pending : pendingByKey.values()) {
            if (pending.runId() == runId
                    && pendingByKey.remove(key(pending.runId(), pending.stepId()), pending)) {
                pending.future().complete(false);
            }
        }
        lastApproverByKey.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
