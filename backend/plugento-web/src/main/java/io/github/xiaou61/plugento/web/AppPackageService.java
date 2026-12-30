package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 应用包（portable app package，ADR-0082）：把 Agent（含提示词模板内容与变量值）以及只引用该 Agent 的工作流定义
 * 导出为可移植 JSON，再导入到（同一或另一）工作区生成新的 Agent / 提示词模板 / 工作流。
 * 不打包模型配置（modelProfileId）、配额、知识库内容、插件/技能本体与审批人用户 ID（导入后为仅 ADMIN / 空审批人）。
 */
@Service
public class AppPackageService {

    public static final String FORMAT = "plugento.app-package";
    public static final int VERSION = 1;
    private static final int MAX_WORKFLOWS = 20;
    private static final int PAGE_SIZE = 100;

    public record PromptTemplateDef(String key, String name, String description, String category, List<String> tags,
            String content, List<PromptTemplateApi.PromptVariable> variables) {}

    public record AppAgent(Long sourceId, String name, String description, String systemPrompt, String icon,
            AgentProfileApi.AgentAvatar avatar, String category, List<String> skillKeys, String runtimeKind,
            List<String> pluginKeys, List<String> knowledgeBaseKeys, Map<String, String> promptVariables,
            PromptTemplateDef promptTemplate) {}

    public record WorkflowDef(String name, String description, Boolean enabled, List<WorkflowApi.StepInput> steps) {}

    public record AppPackage(String format, int version, String exportedAt, AppAgent agent,
            List<WorkflowDef> workflows) {}

    public record ImportResult(AgentProfileApi.AgentProfileView agent, Long promptTemplateId,
            boolean promptTemplateCreated, List<Long> workflowIds) {}

    private final AgentProfileApi agentProfileApi;
    private final PromptTemplateApi promptTemplateApi;
    private final ObjectProvider<WorkflowApi> workflowApi;
    private final PlatformSettingsApi settingsApi;

    public AppPackageService(AgentProfileApi agentProfileApi, PromptTemplateApi promptTemplateApi,
            ObjectProvider<WorkflowApi> workflowApi, PlatformSettingsApi settingsApi) {
        this.agentProfileApi = agentProfileApi;
        this.promptTemplateApi = promptTemplateApi;
        this.workflowApi = workflowApi;
        this.settingsApi = settingsApi;
    }

    public AppPackage exportPackage(long workspaceId, long agentProfileId) {
        AgentProfileApi.AgentProfileView profile = agentProfileApi.get(workspaceId, agentProfileId);
        PromptTemplateDef templateDef = null;
        if (profile.promptTemplateId() != null) {
            PromptTemplateApi.PromptTemplateView template = promptTemplateApi.get(workspaceId,
                    profile.promptTemplateId());
            String content;
            List<PromptTemplateApi.PromptVariable> variables;
            if (profile.promptVersionNo() != null) {
                PromptTemplateApi.PromptVersionView version = promptTemplateApi.version(workspaceId, template.id(),
                        profile.promptVersionNo());
                content = version.content();
                variables = version.variables();
            } else {
                content = template.publishedContent() != null ? template.publishedContent() : template.content();
                variables = template.variables();
            }
            templateDef = new PromptTemplateDef(template.key(), template.name(), template.description(),
                    template.category(), template.tags(), content == null ? "" : content,
                    variables == null ? List.of() : variables);
        }
        AppAgent agent = new AppAgent(profile.id(), profile.name(), profile.description(), profile.systemPrompt(),
                profile.icon(), profile.avatar(), profile.category(), profile.skillKeys(), profile.runtimeKind(),
                profile.pluginKeys(), profile.knowledgeBaseKeys(), profile.promptVariables(), templateDef);
        return new AppPackage(FORMAT, VERSION, Instant.now().toString(), agent,
                collectWorkflows(workspaceId, agentProfileId));
    }

    private List<WorkflowDef> collectWorkflows(long workspaceId, long agentProfileId) {
        WorkflowApi api = availableWorkflowApi(workspaceId);
        if (api == null) {
            return List.of();
        }
        List<WorkflowDef> out = new ArrayList<>();
        int page = 1;
        while (true) {
            PageResult<WorkflowApi.WorkflowView> result = api.listWorkflows(workspaceId, new PageQuery(page, PAGE_SIZE));
            for (WorkflowApi.WorkflowView wf : result.items()) {
                List<WorkflowApi.StepView> steps = wf.steps() == null ? List.of() : wf.steps();
                // 子流程步骤引用工作区内另一个工作流 ID，跨工作区导入无法保证引用存在，不随应用包导出。
                if (steps.stream().anyMatch(step -> "subflow".equals(step.type()))) {
                    continue;
                }
                boolean hasAgentStep = steps.stream().anyMatch(step -> "agent".equals(step.type())
                        || ("parallel".equals(step.type()) && step.subSteps() != null && !step.subSteps().isEmpty()));
                if (!hasAgentStep) {
                    continue;
                }
                boolean onlyThisAgent = steps.stream().allMatch(step -> {
                    if ("agent".equals(step.type())) {
                        return step.agentProfileId() != null && step.agentProfileId() == agentProfileId;
                    }
                    if ("parallel".equals(step.type()) && step.subSteps() != null) {
                        return step.subSteps().stream().allMatch(sub -> sub.agentProfileId() != null
                                && sub.agentProfileId() == agentProfileId);
                    }
                    return true;
                });
                if (!onlyThisAgent) {
                    continue;
                }
                List<WorkflowApi.StepInput> defs = new ArrayList<>();
                for (WorkflowApi.StepView step : steps) {
                    boolean agentStep = "agent".equals(step.type());
                    boolean approvalStep = "approval".equals(step.type());
                    boolean parallelStep = "parallel".equals(step.type());
                    List<WorkflowApi.ParallelSubStep> subSteps = parallelStep && step.subSteps() != null
                            ? step.subSteps().stream().map(sub -> new WorkflowApi.ParallelSubStep(sub.name(), null,
                                    sub.prompt())).toList()
                            : null;
                    defs.add(new WorkflowApi.StepInput(step.name(), step.type(), null, step.prompt(), step.condition(),
                            step.trueStep(), step.falseStep(), approvalStep ? step.approvalMode() : null,
                            approvalStep ? List.of() : null, approvalStep ? step.timeoutMinutes() : null,
                            agentStep || parallelStep ? step.timeoutSeconds() : null,
                            agentStep ? step.maxRetries() : null, subSteps, parallelStep ? step.onError() : null,
                            null, null));
                }
                out.add(new WorkflowDef(wf.name(), wf.description(), wf.enabled(), defs));
            }
            if (result.items().isEmpty() || (long) page * PAGE_SIZE >= result.total()) {
                break;
            }
            page++;
        }
        return out;
    }

    public ImportResult importPackage(long workspaceId, long userId, AppPackage pkg) {
        if (pkg == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (!FORMAT.equals(pkg.format())) {
            throw new IllegalArgumentException("不支持的应用包格式：" + pkg.format());
        }
        if (pkg.version() != VERSION) {
            throw new IllegalArgumentException("不支持的应用包版本：" + pkg.version());
        }
        AppAgent agent = pkg.agent();
        if (agent == null) {
            throw new IllegalArgumentException("应用包缺少 agent");
        }
        if (agent.name() == null || agent.name().isBlank()) {
            throw new IllegalArgumentException("应用包 agent.name 不能为空");
        }
        List<WorkflowDef> workflows = pkg.workflows() == null ? List.of() : pkg.workflows();
        if (workflows.size() > MAX_WORKFLOWS) {
            throw new IllegalArgumentException("应用包工作流过多（最多 " + MAX_WORKFLOWS + " 个）");
        }
        if (!workflows.isEmpty() && availableWorkflowApi(workspaceId) == null) {
            throw new IllegalArgumentException("工作流模块未启用，无法导入含工作流的应用包");
        }
        Long templateId = null;
        boolean templateCreated = false;
        if (agent.promptTemplate() != null) {
            PromptTemplateDef tpl = agent.promptTemplate();
            if (tpl.key() == null || tpl.key().isBlank()) {
                throw new IllegalArgumentException("应用包提示词模板缺少 key");
            }
            PromptTemplateApi.PromptTemplateSummary existing = null;
            for (PromptTemplateApi.PromptTemplateSummary summary : promptTemplateApi.options(workspaceId)) {
                if (tpl.key().equals(summary.key())) {
                    existing = summary;
                    break;
                }
            }
            if (existing != null) {
                templateId = existing.id();
            } else {
                PromptTemplateApi.PromptTemplateView created = promptTemplateApi.create(workspaceId, userId,
                        new PromptTemplateApi.PromptTemplateInput(tpl.key(),
                                tpl.name() == null || tpl.name().isBlank() ? tpl.key() : tpl.name(),
                                tpl.description(), tpl.category(), tpl.tags(),
                                tpl.content() == null ? "" : tpl.content(),
                                tpl.variables() == null ? List.of() : tpl.variables(), "导入应用包"));
                templateId = created.id();
                templateCreated = true;
            }
            PromptTemplateApi.PromptTemplateView template = promptTemplateApi.get(workspaceId, templateId);
            if (template.publishedVersion() == null && template.currentVersion() > 0) {
                promptTemplateApi.publish(workspaceId, templateId, template.currentVersion());
            }
        }
        List<Long> createdWorkflowIds = new ArrayList<>();
        AgentProfileApi.AgentProfileView createdAgent = null;
        try {
            AgentProfileApi.AgentProfileInput input = new AgentProfileApi.AgentProfileInput(
                    agent.name().trim(), agent.description(), agent.systemPrompt(), null, false, true,
                    agent.icon(), agent.avatar(), agent.category(),
                    agent.skillKeys() == null ? List.of() : agent.skillKeys(),
                    agent.runtimeKind() == null || agent.runtimeKind().isBlank() ? "NATIVE" : agent.runtimeKind(),
                    agent.pluginKeys(), agent.knowledgeBaseKeys(), null, templateId, null,
                    agent.promptVariables() == null ? Map.of() : agent.promptVariables());
            createdAgent = agentProfileApi.create(workspaceId, input);
            final long createdAgentId = createdAgent.id();
            if (!workflows.isEmpty()) {
                WorkflowApi api = availableWorkflowApi(workspaceId);
                for (WorkflowDef def : workflows) {
                    if (def == null) {
                        throw new IllegalArgumentException("应用包包含空的工作流定义");
                    }
                    List<WorkflowApi.StepInput> steps = new ArrayList<>();
                    if (def.steps() != null) {
                        for (WorkflowApi.StepInput s : def.steps()) {
                            if (s == null) {
                                throw new IllegalArgumentException("工作流包含空步骤");
                            }
                            boolean agentStep = "agent".equals(s.type());
                            boolean approvalStep = "approval".equals(s.type());
                            boolean parallelStep = "parallel".equals(s.type());
                            List<WorkflowApi.ParallelSubStep> subSteps = parallelStep && s.subSteps() != null
                                    ? s.subSteps().stream().map(sub -> new WorkflowApi.ParallelSubStep(sub.name(),
                                            createdAgentId, sub.prompt())).toList()
                                    : null;
                            steps.add(new WorkflowApi.StepInput(s.name(), s.type(),
                                    agentStep ? createdAgentId : null, s.prompt(), s.condition(), s.trueStep(),
                                    s.falseStep(), approvalStep ? s.approvalMode() : null,
                                    approvalStep ? List.of() : null, approvalStep ? s.timeoutMinutes() : null,
                                    agentStep || parallelStep ? s.timeoutSeconds() : null,
                                    agentStep ? s.maxRetries() : null, subSteps,
                                    parallelStep ? s.onError() : null, s.subWorkflowId(), s.inputTemplate()));
                        }
                    }
                    WorkflowApi.WorkflowView wf = api.createWorkflow(workspaceId, userId,
                            new WorkflowApi.WorkflowInput(def.name(), def.description(), steps, def.enabled()));
                    createdWorkflowIds.add(wf.id());
                }
            }
            return new ImportResult(createdAgent, templateId, templateCreated, List.copyOf(createdWorkflowIds));
        } catch (RuntimeException e) {
            WorkflowApi api = availableWorkflowApi(workspaceId);
            if (api != null) {
                for (Long wfId : createdWorkflowIds) {
                    try {
                        api.deleteWorkflow(workspaceId, wfId);
                    } catch (RuntimeException ignored) {
                        // 导入失败后的尽力补偿
                    }
                }
            }
            if (createdAgent != null) {
                try {
                    agentProfileApi.delete(workspaceId, createdAgent.id());
                } catch (RuntimeException ignored) {
                    // 导入失败后的尽力补偿
                }
            }
            if (templateCreated && templateId != null) {
                try {
                    promptTemplateApi.delete(workspaceId, templateId);
                } catch (RuntimeException ignored) {
                    // 导入失败后的尽力补偿
                }
            }
            throw e;
        }
    }

    private WorkflowApi availableWorkflowApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
            return null;
        }
        return workflowApi.getIfAvailable();
    }
}
