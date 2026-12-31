package io.github.xiaou61.plugento.kernel.api.eval;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Agent 评测中心（可选模块 plugento-eval）：评测集/用例/回归运行结果，坏例标注队列
 * （ADR-0049 / ADR-0095），以及评测中心 3.0 的轨迹指标、模拟用户/环境、在线抽样评测与 A/B 实验（ADR-0106）。
 */
public interface EvalApi {

    record DatasetView(long id, String name, String description, long agentProfileId, int caseCount,
            long createdBy, Instant createdAt, Instant updatedAt) {}

    record DatasetInput(String name, String description, Long agentProfileId) {}

    /** 评测用例视图：expectedTools 为期望工具集合，followUps 为脚本化多轮用户消息，mockResponses 为 mock 工具/HTTP 配置。 */
    record CaseView(long id, long datasetId, String name, String input, String expected, String matchMode,
            List<String> expectedTools, List<String> followUps, Map<String, Object> mockResponses) {
        public CaseView {
            expectedTools = expectedTools == null ? List.of() : List.copyOf(expectedTools);
            followUps = followUps == null ? List.of() : List.copyOf(followUps);
        }
    }

    record CaseInput(String name, String input, String expected, String matchMode,
            List<String> expectedTools, List<String> followUps, Map<String, Object> mockResponses) {
        /** 兼容 0.0.2-rc.1 及更早调用方（无轨迹/模拟配置）。 */
        public CaseInput(String name, String input, String expected, String matchMode) {
            this(name, input, expected, matchMode, null, null, null);
        }
    }

    /** 单用例轨迹指标（ADR-0106）：步骤数/冗余调用/无效工具错误率/首次成功步数/工具选择准确率。 */
    record TrajectoryView(int steps, int redundantCalls, int invalidToolErrors, Double invalidToolRate,
            Integer firstSuccessStep, List<String> expectedTools, List<String> actualTools,
            Double toolSelectionAccuracy, boolean trajectoryPassed) {
        public TrajectoryView {
            expectedTools = expectedTools == null ? List.of() : List.copyOf(expectedTools);
            actualTools = actualTools == null ? List.of() : List.copyOf(actualTools);
        }
    }

    record ResultView(long caseId, String caseName, String input, String expected, String actual,
            boolean passed, long latencyMs, String errorMessage, TrajectoryView trajectory) {}

    record RunView(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, Long p95LatencyMs,
            Long avgTtftMs, BigDecimal totalCost, Double toolAccuracy, Double avgSteps, Integer redundantCalls,
            Double invalidToolRate, Double avgFirstSuccessStep, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt, List<ResultView> results) {}

    record RunSummary(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, Long p95LatencyMs,
            Long avgTtftMs, BigDecimal totalCost, Double toolAccuracy, Double avgSteps, Integer redundantCalls,
            Double invalidToolRate, Double avgFirstSuccessStep, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt) {}

    /** 评测集导出（含用例，可用于跨环境/跨工作区导入）。 */
    record DatasetExportView(DatasetView dataset, List<CaseView> cases) {}

    /** 导入（幂等）内置 OWASP Agentic 安全红队基线评测集到指定 Agent（ADR-0103）。 */
    DatasetView importSecurityBaseline(long workspaceId, long userId, Long agentProfileId);

    record DatasetImportInput(List<CaseInput> cases) {}

    /** 坏例标注视图（ADR-0095）：status ∈ OPEN / CLAIMED / RESOLVED / IGNORED；sourceType 增 ONLINE_SAMPLE（ADR-0106）。 */
    record AnnotationView(long id, String sourceType, long sourceId, Long runId, String title, String input,
            String actual, String note, List<String> tags, String status, Long assigneeId, long createdBy,
            Instant createdAt, Instant updatedAt) {}

    record AnnotationInput(String sourceType, Long sourceId, Long runId, String title, String input,
            String actual, String note, List<String> tags) {}

    record AnnotationUpdateInput(String note, List<String> tags, String status, Long assigneeId) {}

    // ---------- 在线抽样评测（ADR-0106） ----------

    /** 在线抽样配置：enabled 开关、sampleRate 采样百分比（0~100，按 run_id % 100 < sampleRate 确定性抽样）、rubric 评分标准。 */
    record OnlineConfigView(boolean enabled, int sampleRate, String rubric, long updatedBy, Instant updatedAt) {}

    record OnlineConfigInput(Boolean enabled, Integer sampleRate, String rubric) {}

    /** 在线抽样样本：status ∈ PENDING / PASS / FAIL / ERROR；input/output 为脱敏后文本。 */
    record OnlineSampleView(long id, long workspaceId, long runId, long sessionId, Long agentProfileId,
            String status, String verdict, String reason, String input, String output, Integer promptTokens,
            Integer completionTokens, Long annotationId, Instant sampledAt, Instant judgedAt) {}

    record OnlineScanResult(int sampled, int judged, int flagged) {}

    // ---------- A/B 实验（ADR-0106） ----------

    /** 实验变体：label 显示名；agentProfileId 可选基准 Agent；systemPrompt/modelProfileId 为提示词/模型覆盖（临时克隆 Agent 执行）。 */
    record ExperimentVariant(String label, Long agentProfileId, String systemPrompt, Long modelProfileId) {}

    record ExperimentInput(String name, Long datasetId, ExperimentVariant variantA, ExperimentVariant variantB) {}

    /** A/B 实验视图：winsA/winsB/ties 为逐用例通过对比；winRateA/winRateB = 胜场 / totalCases；costDiff = costA - costB。 */
    record ExperimentView(long id, long datasetId, String datasetName, String name, String status,
            ExperimentVariant variantA, ExperimentVariant variantB, Long runAId, Long runBId, int totalCases,
            int winsA, int winsB, int ties, Double winRateA, Double winRateB, BigDecimal costA,
            BigDecimal costB, BigDecimal costDiff, String errorMessage, long createdBy, Instant createdAt,
            Instant startedAt, Instant finishedAt) {}

    PageResult<DatasetView> listDatasets(long workspaceId, PageQuery query);

    DatasetView getDataset(long workspaceId, long id);

    DatasetView createDataset(long workspaceId, long userId, DatasetInput input);

    DatasetView updateDataset(long workspaceId, long id, DatasetInput input);

    void deleteDataset(long workspaceId, long id);

    List<CaseView> listCases(long workspaceId, long datasetId);

    CaseView createCase(long workspaceId, long datasetId, CaseInput input);

    CaseView updateCase(long workspaceId, long datasetId, long caseId, CaseInput input);

    void deleteCase(long workspaceId, long datasetId, long caseId);

    /** 导出评测集与全部用例（ADR-0095）。 */
    DatasetExportView exportDataset(long workspaceId, long datasetId);

    /** 批量导入用例到已有评测集（逐条校验，返回导入后的用例列表；非法条目整批拒绝）。 */
    List<CaseView> importCases(long workspaceId, long datasetId, DatasetImportInput input);

    RunView startRun(long workspaceId, long userId, long datasetId);

    /** 治理中心聚合：评测集健康摘要（所属 Agent、用例数、最近一次运行状态/通过数/时间；无运行则 latestRunStatus 为空）。 */
    record DatasetHealth(long datasetId, String name, long agentProfileId, int caseCount,
            String latestRunStatus, Integer totalCases, Integer passedCases, Instant latestRunAt) {}

    PageResult<RunSummary> listRuns(long workspaceId, Long datasetId, PageQuery query);

    /** 治理中心聚合：工作区全部评测集健康摘要（不触发评测执行）。 */
    List<DatasetHealth> datasetHealth(long workspaceId);

    RunView getRun(long workspaceId, long runId);

    PageResult<AnnotationView> listAnnotations(long workspaceId, String status, String tag, PageQuery query);

    AnnotationView createAnnotation(long workspaceId, long userId, AnnotationInput input);

    AnnotationView updateAnnotation(long workspaceId, long userId, long id, AnnotationUpdateInput input);

    AnnotationView claimAnnotation(long workspaceId, long userId, long id);

    void deleteAnnotation(long workspaceId, long id);

    OnlineConfigView getOnlineConfig(long workspaceId);

    OnlineConfigView saveOnlineConfig(long workspaceId, long userId, OnlineConfigInput input);

    PageResult<OnlineSampleView> listOnlineSamples(long workspaceId, String status, PageQuery query);

    /** 手动回填扫描：对指定工作区最近 sinceMinutes 分钟内完成的 Run 抽样并跑 LLM Judge。 */
    OnlineScanResult scanOnline(long workspaceId, int sinceMinutes);

    ExperimentView startExperiment(long workspaceId, long userId, ExperimentInput input);

    PageResult<ExperimentView> listExperiments(long workspaceId, PageQuery query);

    ExperimentView getExperiment(long workspaceId, long id);

    void deleteExperiment(long workspaceId, long id);
}
