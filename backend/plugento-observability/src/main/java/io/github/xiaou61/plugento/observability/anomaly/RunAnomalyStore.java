package io.github.xiaou61.plugento.observability.anomaly;

import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.observability.anomaly.RunAnomalyRules.Finding;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 单 Run 异常结果幂等落库：同一 Run 重扫保留首次 detected_at，删除不再命中的旧行（ADR-0089）。 */
@Service
public class RunAnomalyStore {

    private final RunAnomalyMapper mapper;

    public RunAnomalyStore(RunAnomalyMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional
    public void syncRun(long workspaceId, long runId, List<Finding> findings) {
        Instant now = Instant.now();
        List<RunAnomalyRow> existing = mapper.listByRunIdForSync(runId);
        Map<String, RunAnomalyRow> byRule = new LinkedHashMap<>();
        for (RunAnomalyRow row : existing) {
            byRule.put(row.rule, row);
        }
        Set<String> hitRules = new HashSet<>();
        for (Finding finding : findings) {
            hitRules.add(finding.rule());
            String evidenceJson = Utils.stringifyOrFallback(finding.evidence(), "{}");
            if (evidenceJson != null && evidenceJson.length() > 4000) {
                evidenceJson = Utils.truncate(evidenceJson, 4000);
            }
            RunAnomalyRow row = byRule.get(finding.rule());
            if (row != null) {
                row.severity = finding.severity();
                row.summary = finding.summary();
                row.evidenceJson = evidenceJson;
                row.updatedAt = now;
                mapper.update(row);
            } else {
                RunAnomalyRow created = new RunAnomalyRow();
                created.workspaceId = workspaceId;
                created.runId = runId;
                created.rule = finding.rule();
                created.severity = finding.severity();
                created.summary = finding.summary();
                created.evidenceJson = evidenceJson;
                created.detectedAt = now;
                created.updatedAt = now;
                try {
                    mapper.insert(created);
                } catch (DuplicateKeyException concurrent) {
                    // 多实例同时扫同一 Run：唯一键兜底，改为更新已存在行
                    for (RunAnomalyRow current : mapper.listByRunIdForSync(runId)) {
                        if (current.rule.equals(finding.rule())) {
                            current.severity = finding.severity();
                            current.summary = finding.summary();
                            current.evidenceJson = evidenceJson;
                            current.updatedAt = now;
                            mapper.update(current);
                            break;
                        }
                    }
                }
            }
        }
        for (RunAnomalyRow row : existing) {
            if (!hitRules.contains(row.rule) && row.id != null) {
                mapper.deleteById(row.id);
            }
        }
    }
}
