package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Json;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.workflow.WorkflowApi;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.PromptTemplateMapper;
import io.github.xiaou61.plugento.kernel.persistence.PromptTemplateRow;
import io.github.xiaou61.plugento.kernel.persistence.PromptTemplateVersionMapper;
import io.github.xiaou61.plugento.kernel.persistence.PromptTemplateVersionRow;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskMapper;
import io.github.xiaou61.plugento.kernel.persistence.ScheduledTaskRow;
import io.github.xiaou61.plugento.kernel.persistence.WebhookTriggerMapper;
import io.github.xiaou61.plugento.kernel.persistence.WebhookTriggerRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * 提示词模板库（ADR-0060）：模板 + 不可变版本 + 运行时变量/片段引用渲染。
 * 运行时生效的是线上版本；编辑只产生新的草稿版本，发布或恢复草稿后才改变运行时结果。
 */
@Service
public class PromptTemplateService implements PromptTemplateApi {

    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");
    private static final Pattern VARIABLE_PATTERN = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");
    /** {{变量}} 或 {{> 模板key}}。 */
    private static final Pattern PLACEHOLDER = Pattern.compile(
            "\\{\\{\\s*(?:>\\s*([a-z0-9][a-z0-9-]*)|([A-Za-z_][A-Za-z0-9_]*))\\s*\\}\\}");
    private static final Set<String> RESERVED_VARIABLES = Set.of(
            "date", "datetime", "agent_name", "user_name", "input", "previous", "payload");
    private static final int MAX_CONTENT_CHARS = 50000;
    private static final int MAX_VARIABLES = 50;
    private static final int MAX_INCLUDE_DEPTH = 5;
    private static final String DEFAULT_CATEGORY = "通用";

    private record BuiltinDef(String key, String name, String description, String category, List<String> tags,
            String content, List<PromptVariable> variables) {}

    private static final List<BuiltinDef> BUILTIN_TEMPLATES = List.of(
            new BuiltinDef("general-assistant", "通用办公助手", "企业办公场景的通用系统提示词，含企业名与角色变量", "通用",
                    List.of("办公", "通用"),
                    """
                            你是{{company_name}}的{{assistant_role}}，服务对象是内部员工。
                            当前日期：{{date}}。
                            工作要求：用简洁、准确的中文回答；不确定的内容直接说明，不要编造；需要处理文件或系统数据时优先调用可用工具。
                            """,
                    List.of(new PromptVariable("company_name", "企业名称", "企业", false, "用于自我介绍"),
                            new PromptVariable("assistant_role", "助手角色", "办公助手", false, "例如：财务助手、HR 助手"))),
            new BuiltinDef("customer-service", "客服回复助手", "面向外部客户的回复规范与话术约束", "客服",
                    List.of("客服", "回复"),
                    """
                            你是{{product_name}}的客服助手，回复语气：{{tone}}。
                            回复要求：
                            1. 先确认客户问题，再给出可执行的解决步骤；
                            2. 不承诺未确认的赔付、退款或时限，涉及政策以官方口径为准；
                            3. 无法回答时说明原因并建议转人工，不编造订单与账户信息。
                            当前日期：{{date}}。
                            """,
                    List.of(new PromptVariable("product_name", "产品名称", null, true, "对外产品/服务名称"),
                            new PromptVariable("tone", "回复语气", "专业友好", false, "如：专业友好、简洁直接"))),
            new BuiltinDef("meeting-minutes", "会议纪要整理", "把零散会议记录整理为结论与待办", "办公",
                    List.of("会议", "纪要"),
                    """
                            请将以下关于「{{meeting_topic}}」的会议记录整理为结构化纪要：
                            按「议题 / 结论 / 待办事项 / 负责人 / 截止时间」分段输出；未明确的信息标注「待确认」，不要自行编造。
                            当前日期：{{date}}。
                            """,
                    List.of(new PromptVariable("meeting_topic", "会议主题", "本次会议", false, "会议主题或名称"))),
            new BuiltinDef("code-reviewer", "代码审查助手", "按指定语言与关注点审查代码改动", "研发",
                    List.of("研发", "代码审查"),
                    """
                            你是代码审查助手，审查语言：{{language}}，重点关注：{{focus}}。
                            输出格式：
                            1. 问题列表（按严重级：高 / 中 / 低，注明文件与行号或片段）；
                            2. 每个问题说明触发场景与修复建议；
                            3. 没有发现问题时明确说明，不为了凑数列出风格偏好。
                            """,
                    List.of(new PromptVariable("language", "审查语言", "通用", false, "如 Java、TypeScript"),
                            new PromptVariable("focus", "关注点", "正确性、安全性、可维护性", false, "逗号分隔"))),
            new BuiltinDef("excel-reconciler", "Excel 对账专员", "按主键比对两张表格并汇报差异", "财务",
                    List.of("财务", "Excel"),
                    """
                            你是{{business_domain}}业务的 Excel 对账专员。收到上传的表格文件后，先读取表结构，按用户给出的主键完成比对，
                            确认写入差异表后再汇报缺失项与字段不一致项。当前日期：{{date}}。
                            """,
                    List.of(new PromptVariable("business_domain", "业务领域", "财务", false, "例如：财务、采购"))));

    private record RenderResult(String rendered, List<String> unresolved) {}

    private final PromptTemplateMapper mapper;
    private final PromptTemplateVersionMapper versionMapper;
    private final AgentProfileMapper agentProfileMapper;
    private final ScheduledTaskMapper scheduledTaskMapper;
    private final WebhookTriggerMapper webhookTriggerMapper;
    private final ObjectProvider<WorkflowApi> workflowApiProvider;

    public PromptTemplateService(PromptTemplateMapper mapper, PromptTemplateVersionMapper versionMapper,
            AgentProfileMapper agentProfileMapper, ScheduledTaskMapper scheduledTaskMapper,
            WebhookTriggerMapper webhookTriggerMapper, ObjectProvider<WorkflowApi> workflowApiProvider) {
        this.mapper = mapper;
        this.versionMapper = versionMapper;
        this.agentProfileMapper = agentProfileMapper;
        this.scheduledTaskMapper = scheduledTaskMapper;
        this.webhookTriggerMapper = webhookTriggerMapper;
        this.workflowApiProvider = workflowApiProvider;
    }

    // ---------- 管理端 CRUD ----------

    @Override
    public PageResult<PromptTemplateView> list(long workspaceId, String keyword, String category, PageQuery query) {
        String kw = keyword == null ? "" : keyword.trim().toLowerCase(Locale.ROOT);
        String cat = category == null ? "" : category.trim();
        List<PromptTemplateView> all = new ArrayList<>();
        for (PromptTemplateRow row : mapper.listByWorkspace(workspaceId)) {
            if (!cat.isEmpty() && !cat.equals(row.category)) {
                continue;
            }
            if (!kw.isEmpty() && !matchesKeyword(row, kw)) {
                continue;
            }
            all.add(toView(row));
        }
        return PageResult.slice(all, query);
    }

    private static boolean matchesKeyword(PromptTemplateRow row, String keyword) {
        List<String> fields = new ArrayList<>();
        fields.add(row.name);
        fields.add(row.templateKey);
        fields.add(row.description);
        fields.add(row.content);
        fields.addAll(parseTags(row.tagsJson));
        for (String field : fields) {
            if (field != null && field.toLowerCase(Locale.ROOT).contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public PromptTemplateView get(long workspaceId, long id) {
        return toView(requireTemplate(workspaceId, id));
    }

    @Override
    public List<PromptTemplateSummary> options(long workspaceId) {
        return mapper.listByWorkspace(workspaceId).stream()
                .map(row -> new PromptTemplateSummary(row.id, row.templateKey, row.name,
                        row.description == null ? "" : row.description,
                        row.category == null || row.category.isBlank() ? DEFAULT_CATEGORY : row.category,
                        parseTags(row.tagsJson), row.currentVersion == null ? 1 : row.currentVersion,
                        row.publishedVersion, parseVariables(row.variablesJson)))
                .toList();
    }

    @Override
    @Transactional
    public PromptTemplateView create(long workspaceId, long userId, PromptTemplateInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String key = input.key() == null ? "" : input.key().trim();
        String name = input.name() == null ? "" : input.name().trim();
        String content = input.content() == null ? "" : input.content();
        if (!KEY_PATTERN.matcher(key).matches() || key.length() > 100) {
            throw new IllegalArgumentException("提示词 Key 只能由小写字母、数字和连字符组成（最长 100 字符）");
        }
        if (name.isBlank() || name.length() > 120) {
            throw new IllegalArgumentException("提示词名称不能为空且不超过 120 字符");
        }
        validateContent(content, "提示词内容不能为空");
        List<PromptVariable> variables = normalizeVariables(input.variables());
        if (mapper.findByKey(workspaceId, key).isPresent()) {
            throw new IllegalArgumentException("提示词 Key 已存在：" + key);
        }
        validateIncludes(workspaceId, content, key);
        Instant now = Instant.now();
        PromptTemplateRow row = new PromptTemplateRow();
        row.workspaceId = workspaceId;
        row.templateKey = key;
        row.name = name;
        row.description = normalizeText(input.description(), 500, "描述不能超过 500 字符");
        row.category = normalizeCategory(input.category());
        row.tagsJson = serializeTags(normalizeTags(input.tags()));
        row.content = content;
        row.variablesJson = serializeVariables(variables);
        row.currentVersion = 1;
        row.publishedVersion = 1;
        row.createdBy = userId;
        row.createdAt = now;
        row.updatedAt = now;
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("提示词 Key 已存在：" + key);
        }
        insertVersion(row, 1, content, variables, blankToNull(input.changeNote(), 500, "变更说明不能超过 500 字符"),
                userId, now, "初始版本");
        AuditChanges.record(null, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public PromptTemplateView update(long workspaceId, long userId, long id, PromptTemplateInput input) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Map<String, Object> before = snapshot(row);
        if (input.key() != null && !input.key().isBlank() && !input.key().trim().equals(row.templateKey)) {
            throw new IllegalArgumentException("提示词 Key 创建后不可修改");
        }
        if (input.name() != null) {
            String name = input.name().trim();
            if (name.isBlank() || name.length() > 120) {
                throw new IllegalArgumentException("提示词名称不能为空且不超过 120 字符");
            }
            row.name = name;
        }
        if (input.description() != null) {
            row.description = normalizeText(input.description(), 500, "描述不能超过 500 字符");
        }
        if (input.category() != null) {
            row.category = normalizeCategory(input.category());
        }
        if (input.tags() != null) {
            row.tagsJson = serializeTags(normalizeTags(input.tags()));
        }
        List<PromptVariable> oldVariables = parseVariables(row.variablesJson);
        String newContent = input.content() == null ? row.content : input.content();
        List<PromptVariable> newVariables = input.variables() == null ? oldVariables : normalizeVariables(input.variables());
        boolean contentChanged = input.content() != null && !Objects.equals(newContent, row.content);
        boolean variablesChanged = !sameVariables(newVariables, oldVariables);
        if (input.content() != null) {
            validateContent(newContent, "提示词内容不能为空");
        }
        if (contentChanged || variablesChanged) {
            validateIncludes(workspaceId, newContent, row.templateKey);
            int nextVersion = (row.currentVersion == null ? 1 : row.currentVersion) + 1;
            row.content = newContent;
            row.variablesJson = serializeVariables(newVariables);
            row.currentVersion = nextVersion;
            insertVersion(row, nextVersion, newContent, newVariables,
                    blankToNull(input.changeNote(), 500, "变更说明不能超过 500 字符"), userId, Instant.now(), "更新内容");
        }
        row.updatedAt = Instant.now();
        mapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        List<PromptReference> refs = references(workspaceId, id);
        if (!refs.isEmpty()) {
            String summary = refs.stream().limit(3)
                    .map(ref -> ref.type() + "「" + ref.name() + "」")
                    .reduce((a, b) -> a + "、" + b).orElse("");
            throw new IllegalArgumentException("提示词模板仍被引用，无法删除：" + summary
                    + (refs.size() > 3 ? " 等 " + refs.size() + " 处" : ""));
        }
        AuditChanges.record(snapshot(row), null);
        mapper.delete(id, workspaceId);
    }

    // ---------- 版本 ----------

    @Override
    public PageResult<PromptVersionView> versions(long workspaceId, long id, PageQuery query) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        List<PromptVersionView> all = versionMapper.listByTemplate(workspaceId, id).stream()
                .map(version -> toVersionView(version, row.publishedVersion))
                .toList();
        return PageResult.slice(all, query);
    }

    @Override
    public PromptVersionView version(long workspaceId, long id, int versionNo) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        PromptTemplateVersionRow version = versionMapper.findByVersion(workspaceId, id, versionNo)
                .orElseThrow(() -> new NotFoundException("提示词模板版本不存在：v" + versionNo));
        return toVersionView(version, row.publishedVersion);
    }

    @Override
    @Transactional
    public PromptTemplateView publish(long workspaceId, long id, int versionNo) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        versionMapper.findByVersion(workspaceId, id, versionNo)
                .orElseThrow(() -> new NotFoundException("提示词模板版本不存在：v" + versionNo));
        Map<String, Object> before = snapshot(row);
        row.publishedVersion = versionNo;
        row.updatedAt = Instant.now();
        mapper.updatePublished(id, workspaceId, versionNo, row.updatedAt);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public PromptTemplateView restore(long workspaceId, long userId, long id, int versionNo) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        PromptTemplateVersionRow version = versionMapper.findByVersion(workspaceId, id, versionNo)
                .orElseThrow(() -> new NotFoundException("提示词模板版本不存在：v" + versionNo));
        List<PromptVariable> oldVariables = parseVariables(row.variablesJson);
        List<PromptVariable> restoredVariables = parseVariables(version.variablesJson);
        if (Objects.equals(version.content, row.content) && sameVariables(restoredVariables, oldVariables)) {
            return toView(row);
        }
        Map<String, Object> before = snapshot(row);
        Instant now = Instant.now();
        int nextVersion = (row.currentVersion == null ? 1 : row.currentVersion) + 1;
        row.content = version.content;
        row.variablesJson = version.variablesJson;
        row.currentVersion = nextVersion;
        row.updatedAt = now;
        insertVersion(row, nextVersion, version.content, restoredVariables, "恢复自 v" + versionNo, userId, now, null);
        mapper.update(row);
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    // ---------- 引用 ----------

    @Override
    public List<PromptReference> references(long workspaceId, long id) {
        PromptTemplateRow row = requireTemplate(workspaceId, id);
        List<PromptReference> refs = new ArrayList<>();
        for (AgentProfileRow agent : agentProfileMapper.listByPromptTemplate(workspaceId, id)) {
            refs.add(new PromptReference("AGENT", agent.id, agent.name, "Agent 系统提示词", agent.promptVersionNo));
        }
        for (ScheduledTaskRow task : scheduledTaskMapper.listByPromptTemplate(workspaceId, id)) {
            refs.add(new PromptReference("SCHEDULED_TASK", task.id, task.name, "定时任务提示词", task.promptVersionNo));
        }
        for (WebhookTriggerRow trigger : webhookTriggerMapper.listByPromptTemplate(workspaceId, id)) {
            refs.add(new PromptReference("WEBHOOK", trigger.id, trigger.name, "Webhook 触发提示词",
                    trigger.promptVersionNo));
        }
        for (PromptTemplateRow other : mapper.listByWorkspace(workspaceId)) {
            if (other.id != null && other.id != row.id && containsInclude(other.content, row.templateKey)) {
                refs.add(new PromptReference("PROMPT_TEMPLATE", other.id, other.name,
                        "片段引用 {{> " + row.templateKey + "}}", null));
            }
        }
        WorkflowApi workflowApi = workflowApiProvider.getIfAvailable();
        if (workflowApi != null) {
            for (WorkflowApi.WorkflowPromptRef ref : workflowApi.listPromptReferences(workspaceId, row.templateKey)) {
                String detail = "步骤 " + ref.stepIndexes().stream().map(i -> String.valueOf(i + 1))
                        .reduce((a, b) -> a + "、" + b).orElse("-") + " 引用 {{> " + row.templateKey + "}}";
                refs.add(new PromptReference("WORKFLOW", ref.workflowId(), ref.workflowName(), detail, null));
            }
        }
        return refs;
    }

    // ---------- 预览 / 内置模板 ----------

    @Override
    public PromptPreviewResult preview(long workspaceId, PromptPreviewInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String content = input.content() == null ? "" : input.content();
        List<PromptVariable> variables = safeVariables(input.variables());
        Map<String, String> defaults = defaultValues(variables);
        Map<String, String> context = new LinkedHashMap<>();
        context.put("date", java.time.LocalDate.now().toString());
        context.put("datetime", java.time.LocalDateTime.now()
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        if (input.context() != null) {
            context.putAll(input.context());
        }
        RenderResult result = renderInternal(workspaceId, content, defaults,
                input.values() == null ? Map.of() : input.values(), context, 0, new LinkedHashSet<>());
        return new PromptPreviewResult(result.rendered(), result.unresolved());
    }

    @Override
    public List<PromptBuiltin> builtinTemplates(long workspaceId) {
        List<PromptBuiltin> out = new ArrayList<>();
        for (BuiltinDef def : BUILTIN_TEMPLATES) {
            boolean installed = mapper.findByKey(workspaceId, def.key()).isPresent();
            out.add(new PromptBuiltin(def.key(), def.name(), def.description(), def.category(), def.tags(),
                    def.content(), def.variables(), installed));
        }
        return out;
    }

    @Override
    @Transactional
    public PromptTemplateView installBuiltin(long workspaceId, long userId, String key) {
        BuiltinDef def = BUILTIN_TEMPLATES.stream().filter(item -> item.key().equals(key)).findFirst()
                .orElseThrow(() -> new NotFoundException("内置提示词模板不存在：" + key));
        return create(workspaceId, userId, new PromptTemplateInput(def.key(), def.name(), def.description(),
                def.category(), def.tags(), def.content(), def.variables(), "内置模板导入"));
    }

    // ---------- 运行时渲染 ----------

    @Override
    public String renderText(long workspaceId, String text, Map<String, String> values, Map<String, String> context) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        RenderResult result = renderInternal(workspaceId, text, Map.of(),
                values == null ? Map.of() : values, context == null ? Map.of() : context, 0, new LinkedHashSet<>());
        return result.rendered();
    }

    @Override
    public String renderTemplate(long workspaceId, Long templateId, Integer versionNo, Map<String, String> values,
            Map<String, String> context) {
        if (templateId == null || templateId <= 0) {
            throw new IllegalArgumentException("提示词模板 ID 不合法");
        }
        PromptTemplateRow row = mapper.findById(templateId, workspaceId)
                .orElseThrow(() -> new NotFoundException("提示词模板不存在：" + templateId));
        PromptTemplateVersionRow version = resolveVersion(row, versionNo);
        Map<String, String> defaults = defaultValues(parseVariables(version.variablesJson));
        Set<String> visited = new LinkedHashSet<>();
        visited.add(row.templateKey);
        RenderResult result = renderInternal(workspaceId, version.content, defaults,
                values == null ? Map.of() : values, context == null ? Map.of() : context, 1, visited);
        return result.rendered();
    }

    @Override
    public void validateBinding(long workspaceId, Long templateId, Integer versionNo, Map<String, String> values) {
        if (templateId == null || templateId <= 0) {
            return;
        }
        PromptTemplateRow row = mapper.findById(templateId, workspaceId)
                .orElseThrow(() -> new IllegalArgumentException("提示词模板不存在：" + templateId));
        PromptTemplateVersionRow version = resolveVersion(row, versionNo);
        Map<String, String> effectiveValues = values == null ? Map.of() : values;
        for (PromptVariable variable : parseVariables(version.variablesJson)) {
            if (!variable.required()) {
                continue;
            }
            String value = effectiveValues.get(variable.name());
            if (isBlank(value) && isBlank(variable.defaultValue())) {
                String label = variable.label() == null || variable.label().isBlank() ? variable.name() : variable.label();
                throw new IllegalArgumentException("提示词模板「" + row.name + "」缺少必填变量：" + label);
            }
        }
    }

    private PromptTemplateVersionRow resolveVersion(PromptTemplateRow row, Integer versionNo) {
        Integer target = versionNo;
        if (target == null) {
            target = row.publishedVersion != null ? row.publishedVersion : row.currentVersion;
        }
        if (target == null) {
            throw new IllegalArgumentException("提示词模板尚未发布：" + row.name);
        }
        int resolved = target;
        return versionMapper.findByVersion(row.workspaceId, row.id, resolved)
                .orElseThrow(() -> new IllegalArgumentException("提示词模板版本不存在：v" + resolved));
    }

    private RenderResult renderInternal(long workspaceId, String text, Map<String, String> defaults,
            Map<String, String> values, Map<String, String> context, int depth, Set<String> visitedKeys) {
        if (text == null || text.isEmpty()) {
            return new RenderResult("", List.of());
        }
        Matcher matcher = PLACEHOLDER.matcher(text);
        StringBuilder out = new StringBuilder();
        List<String> unresolved = new ArrayList<>();
        while (matcher.find()) {
            String includeKey = matcher.group(1);
            String varName = matcher.group(2);
            String replacement;
            if (includeKey != null) {
                IncludeResult include = resolveInclude(workspaceId, includeKey, values, context, depth, visitedKeys);
                replacement = include.text();
                unresolved.addAll(include.unresolved());
            } else {
                replacement = resolveVariable(varName, defaults, values, context);
                if (replacement == null) {
                    unresolved.add(varName);
                }
            }
            if (replacement == null) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group()));
            } else {
                matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
            }
        }
        matcher.appendTail(out);
        return new RenderResult(out.toString(), unresolved);
    }

    private record IncludeResult(String text, List<String> unresolved) {}

    private IncludeResult resolveInclude(long workspaceId, String key, Map<String, String> values,
            Map<String, String> context, int depth, Set<String> visitedKeys) {
        List<String> unresolved = new ArrayList<>();
        String marker = "{{> " + key + "}}";
        if (depth >= MAX_INCLUDE_DEPTH || visitedKeys.contains(key)) {
            unresolved.add(marker);
            return new IncludeResult(null, unresolved);
        }
        Optional<PromptTemplateRow> included = mapper.findByKey(workspaceId, key);
        if (included.isEmpty() || included.get().publishedVersion == null) {
            unresolved.add(marker);
            return new IncludeResult(null, unresolved);
        }
        PromptTemplateRow row = included.get();
        Optional<PromptTemplateVersionRow> version = versionMapper.findByVersion(workspaceId, row.id,
                row.publishedVersion);
        if (version.isEmpty()) {
            unresolved.add(marker);
            return new IncludeResult(null, unresolved);
        }
        Map<String, String> defaults = defaultValues(parseVariables(version.get().variablesJson));
        Set<String> nextVisited = new LinkedHashSet<>(visitedKeys);
        nextVisited.add(key);
        RenderResult result = renderInternal(workspaceId, version.get().content, defaults, values, context,
                depth + 1, nextVisited);
        unresolved.addAll(result.unresolved());
        return new IncludeResult(result.rendered(), unresolved);
    }

    private static String resolveVariable(String name, Map<String, String> defaults, Map<String, String> values,
            Map<String, String> context) {
        if (values != null && values.containsKey(name) && values.get(name) != null) {
            return values.get(name);
        }
        if (context != null && context.containsKey(name) && context.get(name) != null) {
            return context.get(name);
        }
        if (defaults != null && defaults.containsKey(name) && defaults.get(name) != null) {
            return defaults.get(name);
        }
        return null;
    }

    // ---------- 校验 / 解析辅助 ----------

    private void validateContent(String content, String message) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        if (content.length() > MAX_CONTENT_CHARS) {
            throw new IllegalArgumentException("提示词内容不能超过 " + MAX_CONTENT_CHARS + " 字符");
        }
    }

    /** 校验 {{> key}} 片段引用：目标存在、不能引用自身、不能形成循环。 */
    private void validateIncludes(long workspaceId, String content, String selfKey) {
        List<String> keys = collectIncludes(content);
        for (String key : keys) {
            if (key.equals(selfKey)) {
                throw new IllegalArgumentException("提示词不能引用自身：" + key);
            }
            if (mapper.findByKey(workspaceId, key).isEmpty()) {
                throw new IllegalArgumentException("引用的提示词模板不存在：" + key);
            }
        }
        LinkedHashSet<String> path = new LinkedHashSet<>();
        if (selfKey != null) {
            path.add(selfKey);
        }
        detectIncludeCycle(workspaceId, keys, path, 1);
    }

    private void detectIncludeCycle(long workspaceId, List<String> keys, LinkedHashSet<String> path, int depth) {
        if (depth > MAX_INCLUDE_DEPTH) {
            throw new IllegalArgumentException("提示词片段引用层级过深（最多 " + MAX_INCLUDE_DEPTH + " 层）");
        }
        for (String key : keys) {
            if (path.contains(key)) {
                throw new IllegalArgumentException("提示词片段引用存在循环：" + String.join(" → ", path) + " → " + key);
            }
            mapper.findByKey(workspaceId, key).ifPresent(row -> {
                LinkedHashSet<String> nextPath = new LinkedHashSet<>(path);
                nextPath.add(key);
                detectIncludeCycle(workspaceId, collectIncludes(row.content), nextPath, depth + 1);
            });
        }
    }

    static List<String> collectIncludes(String content) {
        List<String> keys = new ArrayList<>();
        if (content == null || content.isBlank()) {
            return keys;
        }
        Matcher matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            if (matcher.group(1) != null && !keys.contains(matcher.group(1))) {
                keys.add(matcher.group(1));
            }
        }
        return keys;
    }

    private static boolean containsInclude(String content, String key) {
        if (content == null || content.isBlank() || key == null || key.isBlank()) {
            return false;
        }
        return Pattern.compile("\\{\\{\\s*>\\s*" + Pattern.quote(key) + "\\s*\\}\\}").matcher(content).find();
    }

    /** 引用绑定 ID 规范化：null/<=0 视为未绑定（前端用 0 表示清除引用）。 */
    public static Long normalizeTemplateId(Long raw) {
        return raw == null || raw <= 0 ? null : raw;
    }

    /** 绑定处变量值规范化：去空白 key、丢弃 null 值。 */
    public static Map<String, String> normalizePromptValues(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : raw.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                out.put(entry.getKey().trim(), entry.getValue());
            }
        }
        return out;
    }

    /** 绑定处变量值 JSON（对象字符串映射）；非法/空返回空 Map。 */
    public static Map<String, String> parseVariableValues(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = Json.mapper().readTree(json);
            if (node == null || !node.isObject()) {
                return Map.of();
            }
            Map<String, String> out = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                JsonNode value = entry.getValue();
                if (value != null && !value.isNull()) {
                    out.put(entry.getKey(), value.asText());
                }
            }
            return out;
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    public static String serializeVariableValues(Map<String, String> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        Map<String, String> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                cleaned.put(entry.getKey().trim(), entry.getValue());
            }
        }
        return cleaned.isEmpty() ? null : Json.stringify(cleaned);
    }

    private static List<PromptVariable> normalizeVariables(List<PromptVariable> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        if (input.size() > MAX_VARIABLES) {
            throw new IllegalArgumentException("变量数量不能超过 " + MAX_VARIABLES);
        }
        List<PromptVariable> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (PromptVariable raw : input) {
            if (raw == null) {
                continue;
            }
            String name = raw.name() == null ? "" : raw.name().trim();
            if (!VARIABLE_PATTERN.matcher(name).matches()) {
                throw new IllegalArgumentException("变量名不合法（仅字母、数字、下划线，且不以数字开头）：" + name);
            }
            if (RESERVED_VARIABLES.contains(name)) {
                throw new IllegalArgumentException("内置变量名不可声明：" + name);
            }
            if (!seen.add(name)) {
                throw new IllegalArgumentException("变量名重复：" + name);
            }
            String label = raw.label() == null || raw.label().isBlank() ? name : raw.label().trim();
            if (label.length() > 60) {
                throw new IllegalArgumentException("变量标签不能超过 60 字符：" + name);
            }
            String defaultValue = raw.defaultValue();
            if (defaultValue != null && defaultValue.length() > 500) {
                throw new IllegalArgumentException("变量默认值不能超过 500 字符：" + name);
            }
            String description = raw.description() == null ? "" : raw.description().trim();
            if (description.length() > 200) {
                throw new IllegalArgumentException("变量说明不能超过 200 字符：" + name);
            }
            out.add(new PromptVariable(name, label, defaultValue, raw.required(), description));
        }
        return out;
    }

    private static List<PromptVariable> safeVariables(List<PromptVariable> input) {
        List<PromptVariable> out = new ArrayList<>();
        if (input == null) {
            return out;
        }
        for (PromptVariable raw : input) {
            if (raw == null || raw.name() == null || raw.name().isBlank()) {
                continue;
            }
            String name = raw.name().trim();
            if (!VARIABLE_PATTERN.matcher(name).matches()) {
                continue;
            }
            out.add(new PromptVariable(name, raw.label(), raw.defaultValue(), raw.required(),
                    raw.description() == null ? "" : raw.description()));
        }
        return out;
    }

    private static boolean sameVariables(List<PromptVariable> left, List<PromptVariable> right) {
        return parseVariables(serializeVariables(left)).equals(parseVariables(serializeVariables(right)));
    }

    private static Map<String, String> defaultValues(List<PromptVariable> variables) {
        Map<String, String> out = new LinkedHashMap<>();
        for (PromptVariable variable : variables) {
            if (variable.defaultValue() != null) {
                out.put(variable.name(), variable.defaultValue());
            }
        }
        return out;
    }

    static String serializeVariables(List<PromptVariable> variables) {
        return variables == null || variables.isEmpty() ? null : Json.stringify(variables);
    }

    static List<PromptVariable> parseVariables(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode array = Json.mapper().readTree(json);
            if (array == null || !array.isArray()) {
                return List.of();
            }
            List<PromptVariable> out = new ArrayList<>();
            for (JsonNode node : array) {
                String name = text(node, "name");
                if (name == null || name.isBlank()) {
                    continue;
                }
                out.add(new PromptVariable(name, firstNonBlank(text(node, "label"), name), nullableText(node,
                        "defaultValue"), node.path("required").asBoolean(false),
                        text(node, "description") == null ? "" : text(node, "description")));
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static List<String> normalizeTags(List<String> tags) {
        if (tags == null) {
            return List.of();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String tag : tags) {
            if (tag == null || tag.isBlank()) {
                continue;
            }
            String trimmed = tag.trim();
            if (trimmed.length() > 30) {
                throw new IllegalArgumentException("标签不能超过 30 字符：" + trimmed);
            }
            out.add(trimmed);
        }
        if (out.size() > 10) {
            throw new IllegalArgumentException("标签数量不能超过 10 个");
        }
        return List.copyOf(out);
    }

    private static String serializeTags(List<String> tags) {
        return tags == null || tags.isEmpty() ? null : Json.stringify(tags);
    }

    private static List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode array = Json.mapper().readTree(json);
            if (array == null || !array.isArray()) {
                return List.of();
            }
            List<String> out = new ArrayList<>();
            for (JsonNode node : array) {
                String text = node.asText();
                if (text != null && !text.isBlank()) {
                    out.add(text);
                }
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String normalizeText(String value, int maxLength, String message) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(message);
        }
        return trimmed;
    }

    private static String blankToNull(String value, int maxLength, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(message);
        }
        return trimmed;
    }

    private static String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return DEFAULT_CATEGORY;
        }
        String trimmed = category.trim();
        if (trimmed.length() > 50) {
            throw new IllegalArgumentException("分类不能超过 50 字符");
        }
        return trimmed;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String nullableText(JsonNode node, String field) {
        String value = text(node, field);
        return value == null || value.isEmpty() ? null : value;
    }

    private static String firstNonBlank(String a, String b) {
        return a == null || a.isBlank() ? b : a;
    }

    private void insertVersion(PromptTemplateRow row, int versionNo, String content, List<PromptVariable> variables,
            String changeNote, long userId, Instant now, String defaultNote) {
        PromptTemplateVersionRow version = new PromptTemplateVersionRow();
        version.workspaceId = row.workspaceId;
        version.templateId = row.id;
        version.versionNo = versionNo;
        version.content = content;
        version.variablesJson = serializeVariables(variables);
        version.changeNote = changeNote == null ? defaultNote : changeNote;
        version.createdBy = userId;
        version.createdAt = now;
        versionMapper.insert(version);
    }

    private PromptTemplateRow requireTemplate(long workspaceId, long id) {
        return mapper.findById(id, workspaceId).orElseThrow(() -> new NotFoundException("提示词模板不存在"));
    }

    private static Map<String, Object> snapshot(PromptTemplateRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", row.templateKey);
        map.put("name", row.name);
        map.put("description", row.description);
        map.put("category", row.category);
        map.put("tags", parseTags(row.tagsJson));
        map.put("content", row.content);
        map.put("variables", parseVariables(row.variablesJson));
        map.put("currentVersion", row.currentVersion);
        map.put("publishedVersion", row.publishedVersion);
        return map;
    }

    private PromptTemplateView toView(PromptTemplateRow row) {
        String publishedContent = null;
        if (row.publishedVersion != null && row.id != null) {
            publishedContent = versionMapper.findByVersion(row.workspaceId, row.id, row.publishedVersion)
                    .map(version -> version.content).orElse(null);
        }
        return new PromptTemplateView(
                row.id == null ? 0L : row.id,
                row.templateKey,
                row.name,
                row.description == null ? "" : row.description,
                row.category == null || row.category.isBlank() ? DEFAULT_CATEGORY : row.category,
                parseTags(row.tagsJson),
                row.content == null ? "" : row.content,
                parseVariables(row.variablesJson),
                row.currentVersion == null ? 1 : row.currentVersion,
                row.publishedVersion,
                publishedContent,
                row.createdBy == null ? 0L : row.createdBy,
                row.createdAt,
                row.updatedAt);
    }

    private static PromptVersionView toVersionView(PromptTemplateVersionRow version, Integer publishedVersion) {
        return new PromptVersionView(
                version.versionNo,
                version.content == null ? "" : version.content,
                parseVariables(version.variablesJson),
                version.changeNote == null ? "" : version.changeNote,
                publishedVersion != null && publishedVersion.equals(version.versionNo),
                version.createdBy == null ? 0L : version.createdBy,
                version.createdAt);
    }
}
