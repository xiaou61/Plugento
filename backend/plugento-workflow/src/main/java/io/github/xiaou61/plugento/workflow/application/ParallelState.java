package io.github.xiaou61.plugento.workflow.application;

import java.util.ArrayList;
import java.util.List;

/**
 * 并行步骤运行态（持久化到 workflow_run_steps.sub_steps_json，ADR-0084）：
 * 保存失败策略 onError 与各子步骤的配置快照（name/agentProfileId/prompt）及运行结果
 * （status/sessionId/childRunId/output/errorMessage/startedAt/finishedAt）。
 */
public class ParallelState {

    public String onError = "fail";
    public List<SubStep> items = new ArrayList<>();

    public static class SubStep {
        public String name;
        public Long agentProfileId;
        public String prompt;
        public String status = "PENDING";
        public Long sessionId;
        public Long childRunId;
        public String output;
        public String errorMessage;
        public String startedAt;
        public String finishedAt;
    }

    public List<SubStep> safeItems() {
        if (items == null) {
            items = new ArrayList<>();
        }
        return items;
    }

    public String safeOnError() {
        return "continue".equalsIgnoreCase(onError) ? "continue" : "fail";
    }
}
