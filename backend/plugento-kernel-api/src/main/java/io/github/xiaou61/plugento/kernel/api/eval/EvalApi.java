package io.github.xiaou61.plugento.kernel.api.eval;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;

/** Agent 评测中心（可选模块 plugento-eval）：评测集、用例与回归执行结果。 */
public interface EvalApi {

    record DatasetView(long id, String name, String description, long agentProfileId, int caseCount,
            long createdBy, Instant createdAt, Instant updatedAt) {}

    record DatasetInput(String name, String description, Long agentProfileId) {}

    record CaseView(long id, long datasetId, String name, String input, String expected, String matchMode) {}

    record CaseInput(String name, String input, String expected, String matchMode) {}

    record ResultView(long caseId, String caseName, String input, String expected, String actual,
            boolean passed, long latencyMs, String errorMessage) {}

    record RunView(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt, List<ResultView> results) {}

    record RunSummary(long id, long datasetId, String datasetName, long agentProfileId, long triggeredBy,
            String status, int totalCases, int passedCases, Long avgLatencyMs, String errorMessage,
            Instant createdAt, Instant startedAt, Instant finishedAt) {}

    PageResult<DatasetView> listDatasets(long workspaceId, PageQuery query);

    DatasetView getDataset(long workspaceId, long id);

    DatasetView createDataset(long workspaceId, long userId, DatasetInput input);

    DatasetView updateDataset(long workspaceId, long id, DatasetInput input);

    void deleteDataset(long workspaceId, long id);

    List<CaseView> listCases(long workspaceId, long datasetId);

    CaseView createCase(long workspaceId, long datasetId, CaseInput input);

    CaseView updateCase(long workspaceId, long datasetId, long caseId, CaseInput input);

    void deleteCase(long workspaceId, long datasetId, long caseId);

    RunView startRun(long workspaceId, long userId, long datasetId);

    PageResult<RunSummary> listRuns(long workspaceId, Long datasetId, PageQuery query);

    RunView getRun(long workspaceId, long runId);
}
