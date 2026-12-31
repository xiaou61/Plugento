package io.github.xiaou61.plugento.kernel.api.guardrail;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/**
 * 安全护栏与 DLP 端口（ADR-0092）：工作区级关键词/正则策略（BLOCK 拦截 / REDACT 脱敏），
 * 作用域覆盖用户输入（INPUT）、模型输出（OUTPUT）与工具输出（TOOL），另提供内置 PII 脱敏与工具结果不可信边界开关。
 */
public interface GuardrailApi {

    record PolicyView(long id, String name, String kind, String pattern, String action, String scope,
            boolean enabled, long createdBy, Instant createdAt, Instant updatedAt) {}

    record PolicyInput(String name, String kind, String pattern, String action, String scope, Boolean enabled) {}

    /** 运行时上下文：stage=INPUT/OUTPUT/TOOL；runId/sessionId/agentProfileId 可选，仅用于命中审计定位。 */
    record GuardContext(String stage, Long runId, Long sessionId, Long agentProfileId, String target) {}

    /** 检查结果：blocked 为 true 时调用方应拒绝/中止；text 为脱敏后的文本；hits 为命中的策略名或 PII。 */
    record GuardResult(boolean blocked, String text, List<String> hits) {
        public GuardResult {
            hits = hits == null ? List.of() : List.copyOf(hits);
        }
    }

    PageResult<PolicyView> listPolicies(long workspaceId, PageQuery query);

    PolicyView createPolicy(long workspaceId, long userId, PolicyInput input);

    PolicyView updatePolicy(long workspaceId, long id, PolicyInput input);

    void deletePolicy(long workspaceId, long id);

    GuardResult inspectInput(long workspaceId, String text, GuardContext context);

    GuardResult inspectOutput(long workspaceId, String text, GuardContext context);

    GuardResult inspectToolOutput(long workspaceId, String toolName, String text, GuardContext context);

    /** 记录一次护栏命中审计（仅记录策略名与阶段，不落原文）。 */
    void recordHit(long workspaceId, String stage, GuardResult result, Long runId, Long sessionId);

    /** 内置 PII 脱敏（邮箱/身份证/银行卡/手机号 → ***），不受护栏开关影响；供在线抽样评测等场景先脱敏再评测（ADR-0106）。 */
    String redactPii(String text);
}
