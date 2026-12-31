package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.kernel.api.inspect.RunInspectApi;
import io.github.xiaou61.plugento.kernel.persistence.MessageMapper;
import io.github.xiaou61.plugento.kernel.persistence.MessageRow;
import io.github.xiaou61.plugento.kernel.persistence.RunInspectRow;
import io.github.xiaou61.plugento.kernel.persistence.RunMapper;
import io.github.xiaou61.plugento.kernel.persistence.SessionEventMapper;
import io.github.xiaou61.plugento.kernel.persistence.UsageRecordMapper;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;

/** 运行异常巡检只读端口的内核实现（ADR-0089）：复用现有业务库 mapper，不写任何表。 */
@Service
public class RunInspectService implements RunInspectApi {

    private final RunMapper runMapper;
    private final MessageMapper messageMapper;
    private final SessionEventMapper sessionEventMapper;
    private final UsageRecordMapper usageRecordMapper;

    public RunInspectService(RunMapper runMapper, MessageMapper messageMapper,
            SessionEventMapper sessionEventMapper, UsageRecordMapper usageRecordMapper) {
        this.runMapper = runMapper;
        this.messageMapper = messageMapper;
        this.sessionEventMapper = sessionEventMapper;
        this.usageRecordMapper = usageRecordMapper;
    }

    @Override
    public List<FinishedRun> listFinished(Long workspaceId, String status, Instant since, Instant until,
            long afterId, int limit) {
        int size = Math.max(1, Math.min(limit, 1000));
        return runMapper.listFinishedForInspect(workspaceId, status, since, until, afterId, size).stream()
                .map(RunInspectService::toFinishedRun)
                .toList();
    }

    @Override
    public List<FinishedRun> listFinishedDesc(Long workspaceId, String status, Instant since, Instant until,
            long beforeId, int limit) {
        int size = Math.max(1, Math.min(limit, 1000));
        return runMapper.listFinishedForInspectDesc(workspaceId, status, since, until, beforeId, size).stream()
                .map(RunInspectService::toFinishedRun)
                .toList();
    }

    private static FinishedRun toFinishedRun(RunInspectRow row) {
        return new FinishedRun(
                row.id == null ? 0 : row.id,
                row.workspaceId == null ? 0 : row.workspaceId,
                row.sessionId == null ? 0 : row.sessionId,
                row.agentProfileId,
                row.status,
                row.promptTokens,
                row.completionTokens,
                row.startedAt,
                row.finishedAt);
    }

    @Override
    public String userMessageOfRun(long runId, long sessionId) {
        MessageRow message = messageMapper.findUserMessageByRun(runId);
        if (message == null) {
            message = messageMapper.findLatestUserMessageBySession(sessionId);
        }
        return message == null || message.content == null ? "" : message.content;
    }

    @Override
    public List<EventRow> eventsOfRun(long runId) {
        return sessionEventMapper.listByRun(runId).stream()
                .map(row -> new EventRow(row.type, row.payloadJson, row.createdAt))
                .toList();
    }

    @Override
    public List<Integer> promptTokenBaseline(long workspaceId, Long agentProfileId, Instant since, int limit) {
        return usageRecordMapper.promptTokensByAgentSince(workspaceId, agentProfileId, since, limit);
    }

    @Override
    public List<RunUsage> usageOfRun(long runId) {
        return usageRecordMapper.listByRun(runId).stream()
                .map(row -> new RunUsage(row.model == null ? "" : row.model,
                        row.promptTokens == null ? 0 : row.promptTokens,
                        row.completionTokens == null ? 0 : row.completionTokens))
                .toList();
    }
}
