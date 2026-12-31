package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.admin.UsageAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.persistence.UsageRecordMapper;
import io.github.xiaou61.plugento.kernel.persistence.UsageSummaryRow;
import java.util.List;
import org.springframework.stereotype.Service;

@Service
public class UsageAdminService implements UsageAdminApi {

    private final UsageRecordMapper mapper;

    public UsageAdminService(UsageRecordMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public PageResult<UsageRecordView> list(long workspaceId, PageQuery query) {
        long total = mapper.countByWorkspace(workspaceId);
        List<UsageRecordView> items = mapper.listPageByWorkspace(workspaceId, query.size(), query.offset()).stream()
                .map(row -> new UsageRecordView(
                        row.id == null ? 0 : row.id,
                        row.runId,
                        row.model == null ? "" : row.model,
                        row.promptTokens == null ? 0 : row.promptTokens,
                        row.completionTokens == null ? 0 : row.completionTokens,
                        row.cachedTokens == null ? 0 : row.cachedTokens,
                        row.costAmount,
                        row.currency,
                        row.ttftMs,
                        row.latencyMs == null ? 0 : row.latencyMs,
                        row.createdAt))
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public UsageSummary summary(long workspaceId) {
        UsageSummaryRow row = mapper.summaryByWorkspace(workspaceId);
        if (row == null) {
            return new UsageSummary(0, 0, 0, 0, java.math.BigDecimal.ZERO, 0);
        }
        return new UsageSummary(
                row.requests == null ? 0 : row.requests,
                row.promptTokens == null ? 0 : row.promptTokens,
                row.completionTokens == null ? 0 : row.completionTokens,
                row.cachedTokens == null ? 0 : row.cachedTokens,
                row.totalCost == null ? java.math.BigDecimal.ZERO : row.totalCost,
                row.avgLatencyMs == null ? 0 : row.avgLatencyMs);
    }
}
