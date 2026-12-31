package io.github.xiaou61.plugento.kernel.api.agentic;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.core.ToolDescriptor;
import java.time.Instant;
import java.util.List;

/**
 * Agentic 安全 2.0 端口（ADR-0103 / OWASP Top 10 for Agentic Applications 2026）：
 * 内容污点与指令层级、MCP/插件工具指纹（rug-pull 复核）、确定性注入扫描与安全事件中心（映射 ASI01–ASI10）。
 * 全部由 kernel 实现；模块（knowledge / observability / eval）只通过本接口与 {@code recordEvent} 协作。
 */
public interface AgenticSecurityApi {

    /** OWASP Agentic Top 10 2026 目录（固定顺序 ASI01–ASI10）。 */
    List<AsiCategory> OWASP_ASI = List.of(
            new AsiCategory("ASI01", "目标劫持", "直接或间接提示注入篡改 Agent 目标、计划或决策路径"),
            new AsiCategory("ASI02", "工具滥用与利用", "合法权限下的不安全工具组合、递归/越权调用或工具预算耗尽"),
            new AsiCategory("ASI03", "身份与权限滥用", "委托权限、身份继承或角色绕过导致越权"),
            new AsiCategory("ASI04", "Agentic 供应链污染", "工具描述/Schema/注册表被篡改（工具投毒与 rug-pull）"),
            new AsiCategory("ASI05", "意外代码执行", "Agent 生成或触发的代码/命令未充分校验与隔离"),
            new AsiCategory("ASI06", "记忆与上下文投毒", "长期记忆、检索或上下文被注入恶意指令或虚假事实"),
            new AsiCategory("ASI07", "不安全的 Agent 间通信", "多 Agent 消息被伪造、注入或中间人篡改"),
            new AsiCategory("ASI08", "级联 Agent 失败", "工具链/Agent 依赖失败扩散、资源耗尽或信任链崩溃"),
            new AsiCategory("ASI09", "人机信任利用", "误导性解释、过度自信或错误话术掩盖失败"),
            new AsiCategory("ASI10", "失控 Agent", "目标漂移、共谋、奖励黑客或自主性越界"));

    record AsiCategory(String asi, String name, String description) {}

    record AsiStat(String asi, String name, String description, long total, long open) {}

    /** 安全事件写入（detailJson 不得包含用户原文/凭据，仅放标题、命中规则名与定位 ID）。 */
    record EventInput(String eventType, String asi, String severity, String title, String detailJson,
            Long runId, Long sessionId, Long agentProfileId) {}

    record EventView(long id, String eventType, String asi, String severity, String title, String detailJson,
            Long runId, Long sessionId, Long agentProfileId, String status, Long ackedBy, Instant ackedAt,
            Instant createdAt) {}

    record OverviewView(List<AsiStat> categories, long totalEvents, long openEvents) {}

    record ToolFingerprintView(long id, String toolName, String extensionId, String status,
            String trustedFingerprint, String observedFingerprint, String trustedDescription,
            String observedDescription, String trustedSchema, String observedSchema, Instant detectedAt,
            Long reviewedBy, Instant reviewedAt, Instant createdAt, Instant updatedAt) {}

    /** 工具指纹校验结果：allowed=false 时调用被冻结（疑似 rug-pull，等待管理员复核）。 */
    record ToolCheck(boolean allowed, boolean changed, String status, long fingerprintId) {
        public static ToolCheck allow() {
            return new ToolCheck(true, false, "TRUSTED", 0);
        }
    }

    record ScanResult(boolean suspicious, List<String> hits) {
        public ScanResult {
            hits = hits == null ? List.of() : List.copyOf(hits);
        }

        public static ScanResult clean() {
            return new ScanResult(false, List.of());
        }
    }

    /** protectUntrusted 结果：text 为（可能已包裹的）文本；protected=true 表示已按指令层级包裹。 */
    record ProtectResult(String text, boolean protectedByHierarchy, boolean suspicious, List<String> hits) {
        public ProtectResult {
            hits = hits == null ? List.of() : List.copyOf(hits);
        }
    }

    /** 确定性注入扫描（无 LLM、纯正则）：只返回命中的规则标签，不返回原文。 */
    ScanResult scanInjection(String text);

    /** 记忆投毒防护开关（总开关 + agenticSecurity.memoryGuard，默认关闭）。 */
    boolean memoryGuardEnabled(long workspaceId);

    /** 可选 LLM 注入分类器开关（仅记忆写入等低频路径使用，失败自动降级确定性规则；默认关闭）。 */
    boolean llmClassifierEnabled(long workspaceId);

    /**
     * 按指令层级保护不可信来源内容（检索片段/网页文档/工具输出/长期记忆）：
     * 总开关与对应子开关开启时标记 Run 污点、扫描注入并写安全事件，instructionHierarchy 开启时加不可信边界包裹；
     * 默认关闭时原样返回、不写任何记录。
     */
    ProtectResult protectUntrusted(long workspaceId, Long runId, Long sessionId, String source, String content);

    /** 来自不可信上下文（污点 Run）的写操作是否必须强制人工确认（默认关闭时恒 false）。 */
    boolean requiresUntrustedWriteConfirmation(long workspaceId, Long runId, ToolDescriptor descriptor);

    /** Run 结束后清理污点状态（内存态，单实例语义，与工具已披露集一致）。 */
    void markRunFinished(long runId);

    /**
     * 工具指纹校验（rug-pull 检测）：首次见到登记基线；描述或 Schema 变化时冻结调用、记录事件与审计，
     * 等待管理员复核；指纹未变化直接放行。开关关闭或 pluginTool=false（模块内置工具）时直接放行。
     */
    ToolCheck verifyToolFingerprint(long workspaceId, ToolDescriptor descriptor, boolean pluginTool);

    /** 记录一条安全事件（总开关关闭时不落库，best-effort 失败只 warn）。 */
    void recordEvent(long workspaceId, EventInput input);

    PageResult<EventView> listEvents(long workspaceId, String asi, String eventType, String severity, String status,
            PageQuery query);

    OverviewView overview(long workspaceId);

    EventView ackEvent(long workspaceId, long actorId, long eventId, String status);

    PageResult<ToolFingerprintView> listToolFingerprints(long workspaceId, String status, PageQuery query);

    /** 刷新当前工作区全部插件/MCP 工具指纹（登记新工具、检测变更）；开关关闭时抛 IllegalArgumentException。 */
    int refreshToolFingerprints(long workspaceId);

    ToolFingerprintView approveToolFingerprint(long workspaceId, long actorId, long id);

    ToolFingerprintView rejectToolFingerprint(long workspaceId, long actorId, long id);
}
