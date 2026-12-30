package io.github.xiaou61.plugento.web;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.admin.SkillAdminApi;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.knowledge.KnowledgeApi;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * 应用包（portable app package，ADR-0082/ADR-0085）：把 Agent（含提示词模板内容与变量值）以及只引用该 Agent 的工作流定义
 * 导出为可移植 JSON，再导入到（同一或另一）工作区生成新的 Agent / 提示词模板 / 工作流。
 * 同时带出自定义技能定义（skills）与知识库绑定信息（knowledgeBases）；可选 HMAC-SHA256 签名。
 * 不打包模型配置（modelProfileId）、配额、知识库文档、插件/内置技能、审批人用户 ID 与密钥。
 */
@Service
public class AppPackageService {

    public static final String FORMAT = "plugento.app-package";
    public static final int VERSION = 1;
    private static final int MAX_WORKFLOWS = 20;
    private static final int MAX_SKILLS = 50;
    private static final int MAX_KNOWLEDGE_BASES = 20;
    private static final int PAGE_SIZE = 100;

    public record PromptTemplateDef(String key, String name, String description, String category, List<String> tags,
            String content, List<PromptTemplateApi.PromptVariable> variables) {}

    public record SkillDef(String key, String name, String description, String promptMd, Boolean enabled) {}

    public record KnowledgeBaseDef(String key, String name, String description) {}

    public record AppAgent(Long sourceId, String name, String description, String systemPrompt, String icon,
            AgentProfileApi.AgentAvatar avatar, String category, List<String> skillKeys, String runtimeKind,
            List<String> pluginKeys, List<String> knowledgeBaseKeys, Map<String, String> promptVariables,
            PromptTemplateDef promptTemplate) {}

    public record WorkflowDef(String name, String description, Boolean enabled, List<WorkflowApi.StepInput> steps) {}

    /** 旧包（无 skills/knowledgeBases/signature 字段）反序列化为 null，按兼容语义处理。 */
    public record AppPackage(String format, int version, String exportedAt, AppAgent agent,
            List<WorkflowDef> workflows, List<SkillDef> skills, List<KnowledgeBaseDef> knowledgeBases,
            String signatureAlg, String signature) {}

    public record ImportResult(AgentProfileApi.AgentProfileView agent, Long promptTemplateId,
            boolean promptTemplateCreated, List<Long> workflowIds, List<String> createdSkillKeys,
            List<String> createdKnowledgeBaseKeys) {}

    private final AgentProfileApi agentProfileApi;
    private final PromptTemplateApi promptTemplateApi;
    private final ObjectProvider<WorkflowApi> workflowApi;
    private final PlatformSettingsApi settingsApi;
    private final SkillAdminApi skillAdminApi;
    private final ObjectProvider<KnowledgeApi> knowledgeApi;
    private final AppPackageSigningService signingService;

    public AppPackageService(AgentProfileApi agentProfileApi, PromptTemplateApi promptTemplateApi,
            ObjectProvider<WorkflowApi> workflowApi, PlatformSettingsApi settingsApi,
            SkillAdminApi skillAdminApi, ObjectProvider<KnowledgeApi> knowledgeApi,
            AppPackageSigningService signingService) {
        this.agentProfileApi = agentProfileApi;
        this.promptTemplateApi = promptTemplateApi;
        this.workflowApi = workflowApi;
        this.settingsApi = settingsApi;
        this.skillAdminApi = skillAdminApi;
        this.knowledgeApi = knowledgeApi;
        this.signingService = signingService;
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
        List<WorkflowDef> workflows = collectWorkflows(workspaceId, agentProfileId);
        List<SkillDef> skills = collectSkills(workspaceId, profile.skillKeys());
        List<KnowledgeBaseDef> knowledgeBases = collectKnowledgeBases(workspaceId, profile.knowledgeBaseKeys());
        AppPackage unsigned = new AppPackage(FORMAT, VERSION, Instant.now().toString(), agent, workflows, skills,
                knowledgeBases, null, null);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("agentId", agentProfileId);
        summary.put("workflows", workflows.size());
        summary.put("skills", skills.size());
        summary.put("knowledgeBases", knowledgeBases.size());
        summary.put("signed", signingService.configured());
        AuditChanges.record("app_package", null, summary);
        if (!signingService.configured()) {
            return unsigned;
        }
        String signature = signingService.sign(unsigned);
        return new AppPackage(FORMAT, VERSION, unsigned.exportedAt(), agent, workflows, skills, knowledgeBases,
                AppPackageSigningService.ALGORITHM, signature);
    }

    private List<SkillDef> collectSkills(long workspaceId, List<String> skillKeys) {
        if (skillKeys == null || skillKeys.isEmpty()) {
            return List.of();
        }
        List<SkillDef> out = new ArrayList<>();
        for (Map.Entry<String, SkillAdminApi.SkillAdminView> entry : loadSkills(workspaceId).entrySet()) {
            if (!skillKeys.contains(entry.getKey())) {
                continue;
            }
            SkillAdminApi.SkillAdminView view = entry.getValue();
            // 插件/内置技能由插件包提供，不随应用包携带定义（引用 key 仍在 agent.skillKeys）
            if (view.id() == null || view.builtin()) {
                continue;
            }
            out.add(new SkillDef(view.key(), view.name(), view.description(), view.promptMd(), view.enabled()));
            if (out.size() >= MAX_SKILLS) {
                break;
            }
        }
        return out;
    }

    private List<KnowledgeBaseDef> collectKnowledgeBases(long workspaceId, List<String> kbKeys) {
        if (kbKeys == null || kbKeys.isEmpty() || availableKnowledgeApi(workspaceId) == null) {
            return List.of();
        }
        Map<String, KnowledgeApi.KnowledgeBaseView> existing = loadKnowledgeBases(workspaceId);
        List<KnowledgeBaseDef> out = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (String key : kbKeys) {
            if (key == null || key.isBlank() || seen.contains(key)) {
                continue;
            }
            seen.add(key);
            KnowledgeApi.KnowledgeBaseView view = existing.get(key);
            if (view != null) {
                out.add(new KnowledgeBaseDef(view.key(), view.name(),
                        view.description() == null ? "" : view.description()));
            } else {
                out.add(new KnowledgeBaseDef(key, key, ""));
            }
            if (out.size() >= MAX_KNOWLEDGE_BASES) {
                break;
            }
        }
        return out;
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
        boolean signed = pkg.signature() != null && !pkg.signature().isBlank();
        if (signed) {
            if (!signingService.configured()) {
                throw new IllegalArgumentException(
                        "应用包已签名，但当前环境未配置 PLUGENTO_APP_PACKAGE_SIGNING_KEY，无法校验签名");
            }
            if (!signingService.verify(pkg, pkg.signatureAlg(), pkg.signature())) {
                throw new IllegalArgumentException("应用包签名校验失败");
            }
        }
        List<SkillDef> skillDefs = pkg.skills() == null ? List.of() : pkg.skills();
        if (skillDefs.size() > MAX_SKILLS) {
            throw new IllegalArgumentException("应用包技能定义过多（最多 " + MAX_SKILLS + " 个）");
        }
        for (SkillDef def : skillDefs) {
            if (def == null || def.key() == null || def.key().isBlank()) {
                throw new IllegalArgumentException("应用包技能定义缺少 key");
            }
            if (def.promptMd() == null || def.promptMd().isBlank()) {
                throw new IllegalArgumentException("应用包技能定义缺少提示词：" + def.key());
            }
        }
        List<KnowledgeBaseDef> kbDefs = pkg.knowledgeBases() == null ? List.of() : pkg.knowledgeBases();
        if (kbDefs.size() > MAX_KNOWLEDGE_BASES) {
            throw new IllegalArgumentException("应用包知识库定义过多（最多 " + MAX_KNOWLEDGE_BASES + " 个）");
        }
        for (KnowledgeBaseDef def : kbDefs) {
            if (def == null || def.key() == null || def.key().isBlank()) {
                throw new IllegalArgumentException("应用包知识库定义缺少 key");
            }
        }
        if (!kbDefs.isEmpty() && availableKnowledgeApi(workspaceId) == null) {
            throw new IllegalArgumentException("知识库模块未启用，无法导入含知识库定义的应用包");
        }

        Long templateId = null;
        boolean templateCreated = false;
        List<Long> createdWorkflowIds = new ArrayList<>();
        List<Long> createdSkillIds = new ArrayList<>();
        List<String> createdSkillKeys = new ArrayList<>();
        List<String> createdKnowledgeBaseKeys = new ArrayList<>();
        AgentProfileApi.AgentProfileView createdAgent = null;
        try {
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
            Map<String, SkillAdminApi.SkillAdminView> existingSkills = loadSkills(workspaceId);
            for (SkillDef def : skillDefs) {
                if (existingSkills.containsKey(def.key())) {
                    continue;
                }
                SkillAdminApi.SkillAdminView created = skillAdminApi.create(workspaceId,
                        new SkillAdminApi.SkillAdminInput(def.key(),
                                def.name() == null || def.name().isBlank() ? def.key() : def.name(),
                                def.description() == null ? "" : def.description(),
                                def.promptMd(), def.enabled() == null || def.enabled()));
                if (created.id() != null) {
                    createdSkillIds.add(created.id());
                    createdSkillKeys.add(created.key());
                }
                existingSkills.put(created.key(), created);
            }
            KnowledgeApi kbApi = availableKnowledgeApi(workspaceId);
            Map<String, KnowledgeApi.KnowledgeBaseView> existingKbs = loadKnowledgeBases(workspaceId);
            for (KnowledgeBaseDef def : kbDefs) {
                if (existingKbs.containsKey(def.key())) {
                    continue;
                }
                KnowledgeApi.KnowledgeBaseView created = kbApi.createBase(workspaceId, userId, def.key(),
                        def.name() == null || def.name().isBlank() ? def.key() : def.name(),
                        def.description() == null ? "" : def.description(), true);
                createdKnowledgeBaseKeys.add(created.key());
                existingKbs.put(created.key(), created);
            }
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
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("agentId", createdAgent.id());
            summary.put("promptTemplateId", templateId);
            summary.put("promptTemplateCreated", templateCreated);
            summary.put("workflowIds", List.copyOf(createdWorkflowIds));
            summary.put("createdSkillKeys", List.copyOf(createdSkillKeys));
            summary.put("createdKnowledgeBaseKeys", List.copyOf(createdKnowledgeBaseKeys));
            summary.put("signed", signed);
            summary.put("signatureVerified", signed);
            AuditChanges.record("app_package", null, summary);
            return new ImportResult(createdAgent, templateId, templateCreated, List.copyOf(createdWorkflowIds),
                    List.copyOf(createdSkillKeys), List.copyOf(createdKnowledgeBaseKeys));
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
            for (Long skillId : createdSkillIds) {
                try {
                    skillAdminApi.delete(workspaceId, skillId);
                } catch (RuntimeException ignored) {
                    // 导入失败后的尽力补偿
                }
            }
            KnowledgeApi kbApi = knowledgeApi.getIfAvailable();
            if (kbApi != null) {
                for (String kbKey : createdKnowledgeBaseKeys) {
                    try {
                        kbApi.deleteBase(workspaceId, kbKey);
                    } catch (RuntimeException ignored) {
                        // 导入失败后的尽力补偿
                    }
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

    private Map<String, SkillAdminApi.SkillAdminView> loadSkills(long workspaceId) {
        Map<String, SkillAdminApi.SkillAdminView> out = new LinkedHashMap<>();
        int page = 1;
        while (true) {
            PageResult<SkillAdminApi.SkillAdminView> result = skillAdminApi.list(workspaceId,
                    new PageQuery(page, PAGE_SIZE));
            for (SkillAdminApi.SkillAdminView view : result.items()) {
                out.putIfAbsent(view.key(), view);
            }
            if (result.items().isEmpty() || (long) page * PAGE_SIZE >= result.total()) {
                break;
            }
            page++;
        }
        return out;
    }

    private Map<String, KnowledgeApi.KnowledgeBaseView> loadKnowledgeBases(long workspaceId) {
        KnowledgeApi api = availableKnowledgeApi(workspaceId);
        Map<String, KnowledgeApi.KnowledgeBaseView> out = new LinkedHashMap<>();
        if (api == null) {
            return out;
        }
        int page = 1;
        while (true) {
            PageResult<KnowledgeApi.KnowledgeBaseView> result = api.listBases(workspaceId,
                    new PageQuery(page, PAGE_SIZE));
            for (KnowledgeApi.KnowledgeBaseView view : result.items()) {
                out.putIfAbsent(view.key(), view);
            }
            if (result.items().isEmpty() || (long) page * PAGE_SIZE >= result.total()) {
                break;
            }
            page++;
        }
        return out;
    }

    private WorkflowApi availableWorkflowApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "workflow")) {
            return null;
        }
        return workflowApi.getIfAvailable();
    }

    private KnowledgeApi availableKnowledgeApi(long workspaceId) {
        if (!settingsApi.isFeatureEnabled(workspaceId, "knowledge")) {
            return null;
        }
        return knowledgeApi.getIfAvailable();
    }
}
