package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.admin.RunAdminApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.RunStepView;
import io.github.xiaou61.plugento.kernel.persistence.RunFeedbackMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.RunRow;
import io.github.xiaou61.plugento.kernel.persistence.RunStepMapper;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class RunAdminService implements RunAdminApi {

    private final RunMapper runMapper;
    private final RunStepMapper runStepMapper;
    private final RunFeedbackMapper runFeedbackMapper;

    public RunAdminService(RunMapper runMapper, RunStepMapper runStepMapper,
            RunFeedbackMapper runFeedbackMapper) {
        this.runMapper = runMapper;
        this.runStepMapper = runStepMapper;
        this.runFeedbackMapper = runFeedbackMapper;
    }

    @Override
    public PageResult<RunAdminView> list(long workspaceId, String status, Long sessionId, PageQuery query) {
        long total = runMapper.countByWorkspace(workspaceId, status, sessionId);
        List<RunAdminView> items = runMapper.listPageByWorkspace(workspaceId, status, sessionId,
                        query.size(), query.offset()).stream()
                .map(this::toView)
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public RunFeedbackSummaryView feedbackSummary(long workspaceId) {
        java.util.Map<String, Object> counts = runFeedbackMapper.countSummaryByWorkspace(workspaceId);
        long up = toLong(counts == null ? null : counts.get("up"));
        long down = toLong(counts == null ? null : counts.get("down"));
        long total = up + down;
        int upRate = total == 0 ? 0 : (int) Math.round(up * 100.0 / total);
        return new RunFeedbackSummaryView(up, down, total, upRate);
    }

    private static long toLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    @Override
    public RunAdminView get(long workspaceId, long runId) {
        RunRow run = runMapper.findByIdAndWorkspace(runId, workspaceId)
                .orElseThrow(() -> new NotFoundException("运行记录不存在"));
        return toView(run);
    }

    @Override
    public List<RunStepView> legacySteps(long runId) {
        return runStepMapper.listByRun(runId).stream()
                .map(row -> new RunStepView(
                        row.id == null ? 0 : row.id,
                        row.seq == null ? 0 : row.seq,
                        row.type,
                        row.toolName,
                        row.requestJson,
                        row.responseJson,
                        row.status,
                        row.errorMessage,
                        row.startedAt,
                        row.finishedAt))
                .toList();
    }

    private RunAdminView toView(RunRow row) {
        return new RunAdminView(row.id, row.sessionId, row.status, row.promptTokens,
                row.completionTokens, row.errorCode, row.errorMessage, row.startedAt, row.finishedAt,
                row.feedback);
    }
}
