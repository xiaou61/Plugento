package io.github.xiaou61.plugento.kernel.api.eval;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Agent 评测中心（可选模块 plugento-eval）：评测集/用例/回归运行结果，以及坏例标注队列（ADR-0049 / ADR-0095）。 */
public interface EvalApi {

    record DatasetView(long id, String name, String description, long agentProfileId, int caseCount,
            long createdBy, Instant createdAt, Instant updatedAt) {}

    record DatasetInput(String name, String description, Long agentProfileId) {}

    record CaseView(long id, long datasetId, String name, String input, String expected, String matchMode) {}

    record CaseInput(String name, String input, String expected, String matchMode) {}

    record ResultView(long caseId, String caseName, String input, String expected, String actual,
            boolean passed, long latencyMs, String errorMessage) {}

    record RunView(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, Long p95LatencyMs,
            Long avgTtftMs, BigDecimal totalCost, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt, List<ResultView> results) {}

    record RunSummary(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, Long p95LatencyMs,
            Long avgTtftMs, BigDecimal totalCost, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt) {}

    /** 评测集导出（含用例，可用于跨环境/跨工作区导入）。 */
    record DatasetExportView(DatasetView dataset, List<CaseView> cases) {}

    /** 导入（幂等）内置 OWASP Agentic 安全红队基线评测集到指定 Agent（ADR-0103）。 */
    DatasetView importSecurityBaseline(long workspaceId, long userId, Long agentProfileId);

    record DatasetImportInput(List<CaseInput> cases) {}

    /** 坏例标注视图（ADR-0095）：status ∈ OPEN / CLAIMED / RESOLVED / IGNORED。 */
    record AnnotationView(long id, String sourceType, long sourceId, Long runId, String title, String input,
            String actual, String note, List<String> tags, String status, Long assigneeId, long createdBy,
            Instant createdAt, Instant updatedAt) {}

    record AnnotationInput(String sourceType, Long sourceId, Long runId, String title, String input,
            String actual, String note, List<String> tags) {}

    record AnnotationUpdateInput(String note, List<String> tags, String status, Long assigneeId) {}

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
}
