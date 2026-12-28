package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.observability.ObservabilityApi.RunStepView;
import java.time.Instant;
import java.util.List;

public interface RunAdminApi {

    record RunAdminView(long id, long sessionId, String status, Integer promptTokens,
            Integer completionTokens, String errorCode, String errorMessage,
            Instant startedAt, Instant finishedAt, String feedback) {}

    /** 管理端反馈统计：有帮助 / 没帮助数量与好评率（百分比，0–100 四舍五入）。 */
    record RunFeedbackSummaryView(long up, long down, long total, int upRate) {}

    PageResult<RunAdminView> list(long workspaceId, String status, Long sessionId, PageQuery query);

    RunFeedbackSummaryView feedbackSummary(long workspaceId);

    RunAdminView get(long workspaceId, long runId);

    /** 旧 run_steps 兼容读取：新 Run 的步骤只写 Trace 库，无 Trace 数据时由可观测模块回退使用。 */
    List<RunStepView> legacySteps(long runId);
}
