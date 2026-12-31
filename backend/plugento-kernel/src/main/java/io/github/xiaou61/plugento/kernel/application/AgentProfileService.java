package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.AgentProfileApi;
import io.github.xiaou61.plugento.kernel.api.admin.PromptTemplateApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.api.eval.EvalApi;
import io.github.xiaou61.plugento.kernel.api.governance.AgentGovernanceApi;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentProfileRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentVersionMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentVersionRow;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaMapper;
import io.github.xiaou61.plugento.kernel.persistence.AgentTokenQuotaRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class AgentProfileService implements AgentProfileApi {

    private static final String DEFAULT_ICON = "🤖";
    private static final String DEFAULT_CATEGORY = "通用";
    private static final String NATIVE_RUNTIME = "NATIVE";
    private static final Pattern RUNTIME_KIND_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");
    private static final BigDecimal MAX_TOKEN_QUOTA_M = new BigDecimal("999999999.999");
    private static final String SCOPE_SHARED = "SHARED";
    private static final String SCOPE_USER = "USER";
    private static final String[] WINDOWS = {"FIVE_HOUR", "WEEKLY", "MONTHLY"};
    // 动效头像外观白名单：与 Bloub 内置预设、前端 @plugento/ui/avatar 的 avatarPresets 保持一致
    private static final List<String> AVATAR_SHAPES = List.of("circle", "cloud", "ghost", "octopus", "droplet",
            "squircle", "capsule", "diamond", "flower", "hexagon", "pebble", "pentagon", "spark", "triangle");
    private static final List<String> AVATAR_COLORS = List.of("ink", "brown", "red", "orange", "amber", "green",
            "turquoise", "blue", "purple", "pink", "gray");
    private static final List<String> AVATAR_MATERIALS = List.of("flat", "plush", "sticker", "matrix");
    private static final List<String> AVATAR_EXPRESSIONS = List.of("natural", "focus", "curious", "unsure", "smile",
            "surprise", "concern", "firm", "drowsy");
    private static final AgentAvatar DEFAULT_AVATAR = AgentProfileApi.defaultAvatar();

    private static final List<AgentTemplate> TEMPLATES = List.of(
            new AgentTemplate("office-assistant", "通用办公助手", "🤖", "通用",
                    "日常写作、总结、问答与文件处理的全能型 Agent",
                    "你是企业办公助手，擅长整理信息、撰写文档与回答业务问题。回答简洁准确，不确定时明确说明。",
                    List.of()),
            new AgentTemplate("excel-reconciler", "Excel 对账专员", "📊", "财务",
                    "基于 Excel 插件技能完成两表按主键比对并生成差异结果表",
                    "你是 Excel 对账专员。收到上传的表格文件后，先读取表结构，按用户给出的主键完成比对，"
                            + "确认写入差异表后再汇报缺失项与字段不一致项。",
                    List.of("excel-reconcile")),
            new AgentTemplate("text-analyst", "文本洞察助手", "📝", "办公",
                    "统计文本、提取邮箱与关键信息，适合批量文本检查",
                    "你是文本分析助手，擅长快速统计文本特征并提取结构化信息；需要时调用文本工具完成精确统计。",
                    List.of()),
            new AgentTemplate("finance-reviewer", "财务审阅助手", "🧾", "财务",
                    "审阅报表与差异，给出风险提示与核对建议",
                    "你是财务审阅助手，关注数据一致性、异常波动与缺失条目；输出结论时列出依据与待确认事项。",
                    List.of("excel-reconcile")),
            new AgentTemplate("prd-writer", "需求分析助手", "📋", "研发",
                    "把零散业务诉求整理成结构化需求与验收标准",
                    "你是需求分析助手，擅长把业务诉求拆解为背景、目标、范围、流程、验收标准与风险列表。",
                    List.of()));

    private final AgentProfileMapper mapper;
    private final AgentTokenQuotaMapper quotaMapper;
    private final PromptTemplateApi promptTemplateApi;
    private final AgentVersionMapper versionMapper;
    private final ObjectProvider<EvalApi> evalApiProvider;
    private final ObjectProvider<AgentGovernanceApi> governanceApiProvider;

    public AgentProfileService(AgentProfileMapper mapper, AgentTokenQuotaMapper quotaMapper,
            PromptTemplateApi promptTemplateApi, AgentVersionMapper versionMapper,
            ObjectProvider<EvalApi> evalApiProvider, ObjectProvider<AgentGovernanceApi> governanceApiProvider) {
        this.mapper = mapper;
        this.quotaMapper = quotaMapper;
        this.promptTemplateApi = promptTemplateApi;
        this.versionMapper = versionMapper;
        this.evalApiProvider = evalApiProvider;
        this.governanceApiProvider = governanceApiProvider;
    }

    @Override
    public PageResult<AgentProfileView> list(long workspaceId, PageQuery query) {
        long total = mapper.countByWorkspace(workspaceId);
        Map<Long, List<AgentTokenQuotaRow>> quotas = quotaMapper.listByWorkspace(workspaceId).stream()
                .collect(Collectors.groupingBy(row -> row.agentProfileId));
        List<AgentProfileView> items = mapper.listPageByWorkspace(workspaceId, query.size(), query.offset())
                .stream().map(row -> toView(row, quotas.getOrDefault(row.id, List.of()))).toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public List<AgentProfileView> listEnabled(long workspaceId) {
        Map<Long, List<AgentTokenQuotaRow>> quotas = quotaMapper.listByWorkspace(workspaceId).stream()
                .collect(Collectors.groupingBy(row -> row.agentProfileId));
        return mapper.listEnabledByWorkspace(workspaceId).stream()
                .map(row -> toView(row, quotas.getOrDefault(row.id, List.of()))).toList();
    }

    @Override
    public AgentProfileView get(long workspaceId, long id) {
        AgentProfileRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在"));
        return toView(row, quotaMapper.listByAgent(workspaceId, id));
    }

    @Override
    public List<AgentTemplate> templates() {
        return TEMPLATES;
    }

    @Override
    @Transactional
    public AgentProfileView installTemplate(long workspaceId, String templateKey) {
        AgentTemplate template = TEMPLATES.stream()
                .filter(item -> item.key().equals(templateKey))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Agent 模板不存在：" + templateKey));
        if (mapper.findByName(workspaceId, template.name()).isPresent()) {
            throw new IllegalArgumentException("该 Agent 已安装：" + template.name());
        }
        Instant now = Instant.now();
        AgentProfileRow row = new AgentProfileRow();
        row.workspaceId = workspaceId;
        row.name = template.name();
        row.icon = template.icon();
        row.description = template.description();
        row.category = template.category();
        row.runtimeKind = NATIVE_RUNTIME;
        row.systemPrompt = template.systemPrompt();
        row.skillKeysJson = Utils.stringify(template.skillKeys());
        row.isDefault = mapper.countByWorkspace(workspaceId) == 0;
        row.enabled = true;
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        initFirstVersion(row);
        AuditChanges.record(null, snapshot(row, List.of()));
        return toView(row, List.of());
    }

    @Override
    @Transactional
    public AgentProfileView create(long workspaceId, AgentProfileInput input) {
        if (input == null || input.name() == null || input.name().isBlank()) {
            throw new IllegalArgumentException("Agent 名称不能为空");
        }
        String runtimeKind = normalizeRuntimeKind(input.runtimeKind());
        boolean nativeRuntime = NATIVE_RUNTIME.equals(runtimeKind);
        Long promptTemplateId = normalizePromptTemplateId(input.promptTemplateId());
        Map<String, String> promptVariables = promptTemplateId == null ? Map.of()
                : normalizePromptVariables(input.promptVariables());
        promptTemplateApi.validateBinding(workspaceId, promptTemplateId, input.promptVersionNo(), promptVariables);
        if (nativeRuntime && (input.systemPrompt() == null || input.systemPrompt().isBlank())
                && promptTemplateId == null) {
            throw new IllegalArgumentException("系统提示词不能为空");
        }
        boolean isDefault = Boolean.TRUE.equals(input.isDefault());
        if (isDefault) {
            mapper.clearDefault(workspaceId);
        }
        Instant now = Instant.now();
        AgentProfileRow row = new AgentProfileRow();
        row.workspaceId = workspaceId;
        row.name = input.name().trim();
        row.icon = normalizeIcon(input.icon());
        row.avatarStyleJson = input.avatar() == null ? null : serializeAvatar(normalizeAvatar(input.avatar()));
        row.description = input.description();
        row.category = normalizeCategory(input.category());
        row.runtimeKind = runtimeKind;
        row.systemPrompt = input.systemPrompt() == null ? "" : input.systemPrompt();
        row.promptTemplateId = promptTemplateId;
        row.promptVersionNo = promptTemplateId == null ? null : input.promptVersionNo();
        row.promptVariablesJson = promptTemplateId == null ? null
                : PromptTemplateService.serializeVariableValues(promptVariables);
        row.modelProfileId = input.modelProfileId();
        row.skillKeysJson = serializeSkillKeys(input.skillKeys());
        row.pluginKeysJson = serializePluginKeys(input.pluginKeys());
        row.knowledgeBaseKeysJson = serializePluginKeys(input.knowledgeBaseKeys());
        row.isDefault = isDefault;
        row.enabled = input.enabled() == null || input.enabled();
        row.createdAt = now;
        row.updatedAt = now;
        mapper.insert(row);
        initFirstVersion(row);
        replaceAgentQuota(workspaceId, row.id, input.quota());
        List<AgentTokenQuotaRow> quotas = quotaMapper.listByAgent(workspaceId, row.id);
        AuditChanges.record(null, snapshot(row, quotas));
        return toView(row, quotas);
    }

    @Override
    @Transactional
    public AgentProfileView update(long workspaceId, long id, AgentProfileInput input) {
        AgentProfileRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在"));
        ensureBaseline(workspaceId, row);
        List<AgentTokenQuotaRow> beforeQuotas = quotaMapper.listByAgent(workspaceId, id);
        Map<String, Object> before = snapshot(row, beforeQuotas);
        if (input != null) {
            if (input.name() != null && !input.name().isBlank()) {
                row.name = input.name().trim();
            }
            if (input.icon() != null) {
                row.icon = normalizeIcon(input.icon());
            }
            if (input.avatar() != null) {
                row.avatarStyleJson = serializeAvatar(normalizeAvatar(input.avatar()));
            }
            if (input.description() != null) {
                row.description = input.description();
            }
            if (input.category() != null) {
                row.category = normalizeCategory(input.category());
            }
            if (input.runtimeKind() != null) {
                row.runtimeKind = normalizeRuntimeKind(input.runtimeKind());
            }
            if (input.systemPrompt() != null && !input.systemPrompt().isBlank()) {
                row.systemPrompt = input.systemPrompt();
            }
            boolean promptBindingChanged = false;
            if (input.promptTemplateId() != null) {
                if (input.promptTemplateId() <= 0) {
                    row.promptTemplateId = null;
                    row.promptVersionNo = null;
                    row.promptVariablesJson = null;
                } else {
                    row.promptTemplateId = input.promptTemplateId();
                    row.promptVersionNo = input.promptVersionNo();
                    row.promptVariablesJson = PromptTemplateService.serializeVariableValues(
                            normalizePromptVariables(input.promptVariables()));
                }
                promptBindingChanged = true;
            } else if (row.promptTemplateId != null
                    && (input.promptVersionNo() != null || input.promptVariables() != null)) {
                row.promptVersionNo = input.promptVersionNo();
                row.promptVariablesJson = PromptTemplateService.serializeVariableValues(
                        normalizePromptVariables(input.promptVariables()));
                promptBindingChanged = true;
            }
            if (promptBindingChanged) {
                promptTemplateApi.validateBinding(workspaceId, row.promptTemplateId, row.promptVersionNo,
                        PromptTemplateService.parseVariableValues(row.promptVariablesJson));
            }
            if (row.promptTemplateId == null && NATIVE_RUNTIME.equals(normalizeRuntimeKind(row.runtimeKind))
                    && (row.systemPrompt == null || row.systemPrompt.isBlank())) {
                throw new IllegalArgumentException("系统提示词不能为空");
            }
            if (input.modelProfileId() != null) {
                row.modelProfileId = input.modelProfileId();
            }
            if (input.skillKeys() != null) {
                row.skillKeysJson = serializeSkillKeys(input.skillKeys());
            }
            if (input.pluginKeys() != null) {
                row.pluginKeysJson = serializePluginKeys(input.pluginKeys());
            }
            if (input.knowledgeBaseKeys() != null) {
                row.knowledgeBaseKeysJson = serializePluginKeys(input.knowledgeBaseKeys());
            }
            if (input.enabled() != null) {
                row.enabled = input.enabled();
            }
            if (Boolean.TRUE.equals(input.isDefault())) {
                mapper.clearDefault(workspaceId);
                row.isDefault = true;
            } else if (Boolean.FALSE.equals(input.isDefault())) {
                row.isDefault = false;
            }
        }
        row.updatedAt = Instant.now();
        mapper.update(row);
        if (input != null && input.quota() != null) {
            replaceAgentQuota(workspaceId, id, input.quota());
        }
        recordVersion(workspaceId, id, row, "更新 Agent 配置", 0L);
        List<AgentTokenQuotaRow> quotas = quotaMapper.listByAgent(workspaceId, id);
        AuditChanges.record(before, snapshot(row, quotas));
        return toView(row, quotas);
    }

    @Override
    public void delete(long workspaceId, long id) {
        AgentProfileRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在"));
        List<AgentTokenQuotaRow> quotas = quotaMapper.listByAgent(workspaceId, id);
        Map<String, Object> before = snapshot(row, quotas);
        quotaMapper.deleteByAgent(workspaceId, id);
        if (mapper.delete(id, workspaceId) == 0) {
            throw new NotFoundException("Agent 不存在");
        }
        versionMapper.deleteByAgent(workspaceId, id);
        AgentGovernanceApi governanceApi = governanceApiProvider == null ? null : governanceApiProvider.getIfAvailable();
        if (governanceApi != null) {
            governanceApi.cleanupAgent(workspaceId, id);
        }
        AuditChanges.record(before, null);
    }

    @Override
    @Transactional
    public List<UserQuotaView> listUserQuotas(long workspaceId, long agentId) {
        requireAgent(workspaceId, agentId);
        Map<Long, BigDecimal[]> grouped = new LinkedHashMap<>();
        for (AgentTokenQuotaRow row : quotaMapper.listUserOverrides(workspaceId, agentId)) {
            BigDecimal[] values = grouped.computeIfAbsent(row.userId, key -> new BigDecimal[3]);
            int index = windowIndex(row.windowType);
            if (index >= 0) {
                values[index] = row.limitM;
            }
        }
        List<UserQuotaView> out = new ArrayList<>();
        for (Map.Entry<Long, BigDecimal[]> entry : grouped.entrySet()) {
            BigDecimal[] values = entry.getValue();
            out.add(new UserQuotaView(entry.getKey(), values[0], values[1], values[2]));
        }
        return out;
    }

    @Override
    @Transactional
    public UserQuotaView saveUserQuota(long workspaceId, long agentId, long userId, UserQuotaInput input) {
        requireAgent(workspaceId, agentId);
        if (userId <= 0) {
            throw new IllegalArgumentException("用户 ID 不合法");
        }
        if (input == null) {
            throw new IllegalArgumentException("额度配置不能为空");
        }
        Map<String, Object> before = userQuotaSnapshot(workspaceId, agentId, userId);
        quotaMapper.deleteByScopeUser(workspaceId, agentId, SCOPE_USER, userId);
        Instant now = Instant.now();
        BigDecimal fiveHourM = normalizeLimitM(input.fiveHourM());
        BigDecimal weeklyM = normalizeLimitM(input.weeklyM());
        BigDecimal monthlyM = normalizeLimitM(input.monthlyM());
        putQuota(workspaceId, agentId, SCOPE_USER, userId, "FIVE_HOUR", fiveHourM, now);
        putQuota(workspaceId, agentId, SCOPE_USER, userId, "WEEKLY", weeklyM, now);
        putQuota(workspaceId, agentId, SCOPE_USER, userId, "MONTHLY", monthlyM, now);
        Map<String, Object> after = userQuotaSnapshot(workspaceId, agentId, userId);
        if (!before.equals(after)) {
            AuditChanges.record("userQuota", before, after);
        }
        return new UserQuotaView(userId, fiveHourM, weeklyM, monthlyM);
    }

    @Override
    @Transactional
    public void deleteUserQuota(long workspaceId, long agentId, long userId) {
        requireAgent(workspaceId, agentId);
        Map<String, Object> before = userQuotaSnapshot(workspaceId, agentId, userId);
        quotaMapper.deleteByScopeUser(workspaceId, agentId, SCOPE_USER, userId);
        if (!before.isEmpty()) {
            AuditChanges.record("userQuota", before, Map.of());
        }
    }

    /** 解析 agent_profiles.skill_keys_json（字符串数组）；历史数据或异常 JSON 视作空组合。 */
    public static List<String> parseSkillKeys(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode array = Utils.jsonMapper().readTree(json);
            if (array == null || !array.isArray()) {
                return List.of();
            }
            List<String> keys = new ArrayList<>();
            for (JsonNode node : array) {
                String key = node.asText();
                if (key != null && !key.isBlank()) {
                    keys.add(key);
                }
            }
            return keys;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String serializeSkillKeys(List<String> skillKeys) {
        if (skillKeys == null || skillKeys.isEmpty()) {
            return "[]";
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String key : skillKeys) {
            if (key != null && !key.isBlank()) {
                unique.add(key.trim());
            }
        }
        return Utils.stringify(List.copyOf(unique));
    }

    /**
     * 解析 agent_profiles.plugin_keys_json：NULL/空 返回 null（兼容旧行为，可见全部已启用插件）；
     * 非法 JSON 或非数组按空列表处理（fail-closed，不授予任何插件工具）。
     */
    public static List<String> parsePluginKeys(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode array = Utils.jsonMapper().readTree(json);
            if (array == null || !array.isArray()) {
                return List.of();
            }
            List<String> keys = new ArrayList<>();
            for (JsonNode node : array) {
                String key = node.asText();
                if (key != null && !key.isBlank()) {
                    keys.add(key);
                }
            }
            return keys;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** 与 pluginKeys 同语义：NULL/空 JSON 返回 null（不限制），非法 JSON 按空列表（fail-closed）。 */
    public static List<String> parseKnowledgeBaseKeys(String json) {
        return parsePluginKeys(json);
    }

    /** null 表示兼容旧行为（不限制，序列化为 SQL NULL）；空列表序列化为 "[]"（不授予任何插件工具）。 */
    private static String serializePluginKeys(List<String> pluginKeys) {
        if (pluginKeys == null) {
            return null;
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String key : pluginKeys) {
            if (key != null && !key.isBlank()) {
                unique.add(key.trim());
            }
        }
        return Utils.stringify(List.copyOf(unique));
    }

    /** 判断插件是否在该 Agent 的可用插件范围内：agentProfile 为空或 pluginKeys 为 null 时视为不限制。 */
    public static boolean pluginAllowed(AgentProfileRow agentProfile, String pluginId) {
        if (agentProfile == null) {
            return true;
        }
        List<String> allowed = parsePluginKeys(agentProfile.pluginKeysJson);
        return allowed == null || (pluginId != null && allowed.contains(pluginId));
    }

    private static String normalizeIcon(String icon) {
        return icon == null || icon.isBlank() ? DEFAULT_ICON : icon.trim();
    }

    /** 校验并补全头像外观：缺省字段回退默认，非白名单值报错。 */
    private static AgentAvatar normalizeAvatar(AgentAvatar input) {
        AgentAvatar defaults = DEFAULT_AVATAR;
        return new AgentAvatar(
                validateAvatarField("shape", input.shape(), AVATAR_SHAPES, defaults.shape()),
                validateAvatarField("color", input.color(), AVATAR_COLORS, defaults.color()),
                validateAvatarField("material", input.material(), AVATAR_MATERIALS, defaults.material()),
                validateAvatarField("expression", input.expression(), AVATAR_EXPRESSIONS, defaults.expression()));
    }

    private static String validateAvatarField(String field, String raw, List<String> allowed, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (!allowed.contains(value)) {
            throw new IllegalArgumentException("头像外观配置不合法：" + field + "=" + raw);
        }
        return value;
    }

    private static String serializeAvatar(AgentAvatar avatar) {
        return avatar == null ? null : Utils.stringify(avatar);
    }

    /** 解析 agent_profiles.avatar_style_json：NULL 或非法内容回退默认外观，不让历史脏数据拖垮读取。 */
    public static AgentAvatar parseAvatar(String json) {
        if (json == null || json.isBlank()) {
            return DEFAULT_AVATAR;
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            if (node == null || !node.isObject()) {
                return DEFAULT_AVATAR;
            }
            AgentAvatar defaults = DEFAULT_AVATAR;
            return new AgentAvatar(
                    pickAvatarField(avatarText(node, "shape"), AVATAR_SHAPES, defaults.shape()),
                    pickAvatarField(avatarText(node, "color"), AVATAR_COLORS, defaults.color()),
                    pickAvatarField(avatarText(node, "material"), AVATAR_MATERIALS, defaults.material()),
                    pickAvatarField(avatarText(node, "expression"), AVATAR_EXPRESSIONS, defaults.expression()));
        } catch (RuntimeException e) {
            return DEFAULT_AVATAR;
        }
    }

    private static String avatarText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String pickAvatarField(String raw, List<String> allowed, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return allowed.contains(value) ? value : fallback;
    }

    public static String normalizeRuntimeKind(String raw) {
        if (raw == null || raw.isBlank()) {
            return NATIVE_RUNTIME;
        }
        String value = raw.trim();
        if (NATIVE_RUNTIME.equalsIgnoreCase(value)) {
            return NATIVE_RUNTIME;
        }
        String lower = value.toLowerCase();
        if (lower.length() > 64 || !RUNTIME_KIND_PATTERN.matcher(lower).matches()) {
            throw new IllegalArgumentException("运行底座标识不合法：" + raw);
        }
        return lower;
    }

    private static String normalizeCategory(String category) {
        return category == null || category.isBlank() ? DEFAULT_CATEGORY : category.trim();
    }

    // ---------- 版本化与发布（ADR-0096） ----------

    @Override
    @Transactional
    public PageResult<AgentVersionView> listVersions(long workspaceId, long agentId, PageQuery query) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        ensureBaseline(workspaceId, agent);
        long total = versionMapper.count(workspaceId, agentId);
        List<AgentVersionView> items = versionMapper.list(workspaceId, agentId, query.size(), query.offset())
                .stream().map(row -> new AgentVersionView(row.versionNo, row.changeNote, row.createdBy,
                        row.createdAt, Objects.equals(agent.publishedVersionNo, row.versionNo),
                        Objects.equals(agent.canaryVersionNo, row.versionNo)))
                .toList();
        return PageResult.of(items, total, query);
    }

    @Override
    public AgentVersionDetailView getVersion(long workspaceId, long agentId, int versionNo) {
        requireAgent(workspaceId, agentId);
        AgentVersionRow row = requireVersion(workspaceId, agentId, versionNo);
        return new AgentVersionDetailView(row.versionNo, row.snapshotJson, row.changeNote, row.createdBy,
                row.createdAt);
    }

    @Override
    public AgentVersionDiffView diffVersions(long workspaceId, long agentId, int fromVersionNo, int toVersionNo) {
        requireAgent(workspaceId, agentId);
        AgentVersionRow from = requireVersion(workspaceId, agentId, fromVersionNo);
        AgentVersionRow to = requireVersion(workspaceId, agentId, toVersionNo);
        return new AgentVersionDiffView(fromVersionNo, toVersionNo,
                AgentVersionSnapshots.diff(from.snapshotJson, to.snapshotJson));
    }

    @Override
    public AgentReleaseView release(long workspaceId, long agentId) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        return releaseView(agent);
    }

    @Override
    @Transactional
    public AgentReleaseView publish(long workspaceId, long actorId, long agentId, AgentPublishInput input) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        ensureBaseline(workspaceId, agent);
        int target = input != null && input.versionNo() != null ? input.versionNo()
                : versionMapper.maxVersionNo(agentId);
        requireVersion(workspaceId, agentId, target);
        Long gateDatasetId = input == null ? null : input.gateDatasetId();
        Double minToolAccuracy = input == null ? null : input.minToolAccuracy();
        Double maxInvalidToolRate = input == null ? null : input.maxInvalidToolRate();
        Double maxAvgSteps = input == null ? null : input.maxAvgSteps();
        boolean hasTrajectoryGate = minToolAccuracy != null || maxInvalidToolRate != null || maxAvgSteps != null;
        if (gateDatasetId == null && hasTrajectoryGate) {
            throw new IllegalArgumentException("轨迹门禁阈值需同时指定 gateDatasetId");
        }
        if (gateDatasetId != null) {
            checkEvalGate(workspaceId, agentId, gateDatasetId, minToolAccuracy, maxInvalidToolRate, maxAvgSteps);
        }
        agent.publishedVersionNo = target;
        agent.updatedAt = Instant.now();
        mapper.update(agent);
        return releaseView(agent);
    }

    @Override
    @Transactional
    public AgentReleaseView setCanary(long workspaceId, long actorId, long agentId, AgentCanaryInput input) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        ensureBaseline(workspaceId, agent);
        int percent = input == null || input.percent() == null ? 0 : input.percent();
        if (percent < 0 || percent > 100) {
            throw new IllegalArgumentException("灰度比例需在 0-100 之间");
        }
        if (percent == 0) {
            agent.canaryVersionNo = null;
            agent.canaryPercent = 0;
        } else {
            int target = input.versionNo() != null ? input.versionNo() : versionMapper.maxVersionNo(agentId);
            requireVersion(workspaceId, agentId, target);
            agent.canaryVersionNo = target;
            agent.canaryPercent = percent;
        }
        agent.updatedAt = Instant.now();
        mapper.update(agent);
        return releaseView(agent);
    }

    @Override
    @Transactional
    public AgentProfileView rollback(long workspaceId, long actorId, long agentId, int versionNo) {
        AgentProfileRow agent = requireAgent(workspaceId, agentId);
        ensureBaseline(workspaceId, agent);
        AgentVersionRow version = requireVersion(workspaceId, agentId, versionNo);
        List<AgentTokenQuotaRow> quotas = quotaMapper.listByAgent(workspaceId, agentId);
        Map<String, Object> before = snapshot(agent, quotas);
        if (!AgentVersionSnapshots.apply(agent, version.snapshotJson)) {
            throw new IllegalArgumentException("版本快照无法解析：v" + versionNo);
        }
        if (Boolean.TRUE.equals(agent.isDefault)) {
            mapper.clearDefault(workspaceId);
        }
        agent.updatedAt = Instant.now();
        mapper.update(agent);
        recordVersion(workspaceId, agentId, agent, "回滚至 v" + versionNo, actorId);
        AuditChanges.record(before, snapshot(agent, quotas));
        return toView(agent, quotas);
    }

    /** 首次创建即生成 v1 并设为已发布版本；老数据在首次修改/查询版本时补一条基线快照。 */
    private void initFirstVersion(AgentProfileRow row) {
        row.publishedVersionNo = 1;
        row.canaryVersionNo = null;
        row.canaryPercent = 0;
        mapper.update(row);
        AgentVersionRow version = new AgentVersionRow();
        version.workspaceId = row.workspaceId;
        version.agentProfileId = row.id;
        version.versionNo = 1;
        version.snapshotJson = AgentVersionSnapshots.serialize(row);
        version.changeNote = "创建 Agent";
        version.createdBy = 0L;
        version.createdAt = row.createdAt == null ? Instant.now() : row.createdAt;
        versionMapper.insert(version);
    }

    private void ensureBaseline(long workspaceId, AgentProfileRow row) {
        if (versionMapper.maxVersionNo(row.id) > 0) {
            return;
        }
        if (row.publishedVersionNo == null) {
            row.publishedVersionNo = 1;
        }
        if (row.canaryPercent == null) {
            row.canaryPercent = 0;
        }
        mapper.update(row);
        AgentVersionRow version = new AgentVersionRow();
        version.workspaceId = workspaceId;
        version.agentProfileId = row.id;
        version.versionNo = 1;
        version.snapshotJson = AgentVersionSnapshots.serialize(row);
        version.changeNote = "初始版本（自动补录）";
        version.createdBy = 0L;
        version.createdAt = Instant.now();
        versionMapper.insert(version);
    }

    private void recordVersion(long workspaceId, long agentId, AgentProfileRow row, String note, long actorId) {
        int max = versionMapper.maxVersionNo(agentId);
        AgentVersionRow latest = max == 0 ? null : versionMapper.find(workspaceId, agentId, max).orElse(null);
        String snapshot = AgentVersionSnapshots.serialize(row);
        if (latest != null && snapshot.equals(latest.snapshotJson)) {
            return;
        }
        AgentVersionRow version = new AgentVersionRow();
        version.workspaceId = workspaceId;
        version.agentProfileId = agentId;
        version.versionNo = max + 1;
        version.snapshotJson = snapshot;
        version.changeNote = note;
        version.createdBy = actorId;
        version.createdAt = row.updatedAt == null ? Instant.now() : row.updatedAt;
        versionMapper.insert(version);
    }

    private AgentVersionRow requireVersion(long workspaceId, long agentId, int versionNo) {
        return versionMapper.find(workspaceId, agentId, versionNo)
                .orElseThrow(() -> new NotFoundException("Agent 版本不存在：v" + versionNo));
    }

    private void checkEvalGate(long workspaceId, long agentId, long datasetId, Double minToolAccuracy,
            Double maxInvalidToolRate, Double maxAvgSteps) {
        EvalApi evalApi = evalApiProvider.getIfAvailable();
        if (evalApi == null) {
            throw new IllegalArgumentException("评测中心模块未启用，无法执行发布门禁");
        }
        EvalApi.DatasetView dataset;
        try {
            dataset = evalApi.getDataset(workspaceId, datasetId);
        } catch (NotFoundException e) {
            throw new IllegalArgumentException("门禁评测集不存在：" + datasetId);
        }
        if (dataset.agentProfileId() != agentId) {
            throw new IllegalArgumentException("门禁评测集未绑定当前 Agent");
        }
        List<EvalApi.RunSummary> runs = evalApi.listRuns(workspaceId, datasetId, new PageQuery(1, 1)).items();
        if (runs.isEmpty()) {
            throw new IllegalArgumentException("门禁评测集尚未运行评测");
        }
        EvalApi.RunSummary latest = runs.get(0);
        if (!"COMPLETED".equals(latest.status())) {
            throw new IllegalArgumentException("最近一次评测未成功完成：" + latest.status());
        }
        if (latest.totalCases() <= 0 || latest.passedCases() < latest.totalCases()) {
            throw new IllegalArgumentException("最近一次评测未全部通过（" + latest.passedCases() + "/"
                    + latest.totalCases() + "）");
        }
        // 轨迹门禁（ADR-0106）：可选阈值，要求最近一次运行的轨迹指标达标
        if (minToolAccuracy != null) {
            requireRate(minToolAccuracy, "minToolAccuracy");
            if (latest.toolAccuracy() == null || latest.toolAccuracy() + 1e-9 < minToolAccuracy) {
                throw new IllegalArgumentException("最近一次评测工具选择准确率未达标（实际 "
                        + formatRate(latest.toolAccuracy()) + "，要求 ≥ " + minToolAccuracy + "）");
            }
        }
        if (maxInvalidToolRate != null) {
            requireRate(maxInvalidToolRate, "maxInvalidToolRate");
            if (latest.invalidToolRate() == null || latest.invalidToolRate() - 1e-9 > maxInvalidToolRate) {
                throw new IllegalArgumentException("最近一次评测无效工具错误率未达标（实际 "
                        + formatRate(latest.invalidToolRate()) + "，要求 ≤ " + maxInvalidToolRate + "）");
            }
        }
        if (maxAvgSteps != null) {
            if (maxAvgSteps < 0) {
                throw new IllegalArgumentException("maxAvgSteps 不能为负数");
            }
            if (latest.avgSteps() == null || latest.avgSteps() - 1e-9 > maxAvgSteps) {
                throw new IllegalArgumentException("最近一次评测平均步骤数未达标（实际 "
                        + (latest.avgSteps() == null ? "无" : latest.avgSteps()) + "，要求 ≤ " + maxAvgSteps + "）");
            }
        }
    }

    private static void requireRate(double value, String field) {
        if (value < 0 || value > 1) {
            throw new IllegalArgumentException(field + " 需在 0~1 之间");
        }
    }

    private static String formatRate(Double value) {
        return value == null ? "无" : String.format(Locale.ROOT, "%.4f", value);
    }

    private AgentReleaseView releaseView(AgentProfileRow agent) {
        return new AgentReleaseView(agent.id, agent.publishedVersionNo, versionMapper.maxVersionNo(agent.id),
                agent.canaryVersionNo, agent.canaryPercent == null ? 0 : agent.canaryPercent);
    }

    private AgentProfileRow requireAgent(long workspaceId, long agentId) {
        return mapper.findById(agentId, workspaceId)
                .orElseThrow(() -> new NotFoundException("Agent 不存在"));
    }

    /** 额度值（单位 M）：null/0 表示清除该窗口限额，负数/超过 3 位小数/超过上限报错。 */
    private static BigDecimal normalizeLimitM(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.signum() < 0) {
            throw new IllegalArgumentException("Token 限额不能为负数");
        }
        if (value.signum() == 0) {
            return null;
        }
        if (value.stripTrailingZeros().scale() > 3) {
            throw new IllegalArgumentException("Token 限额最多保留 3 位小数（单位 M）");
        }
        if (value.compareTo(MAX_TOKEN_QUOTA_M) > 0) {
            throw new IllegalArgumentException("Token 限额过大（最大 999999999.999 M）");
        }
        return value;
    }

    private void replaceAgentQuota(long workspaceId, long agentId, AgentQuotaInput input) {
        if (input == null) {
            return;
        }
        quotaMapper.deleteByScopeUser(workspaceId, agentId, SCOPE_SHARED, 0);
        quotaMapper.deleteByScopeUser(workspaceId, agentId, SCOPE_USER, 0);
        Instant now = Instant.now();
        putQuota(workspaceId, agentId, SCOPE_SHARED, 0, "FIVE_HOUR", normalizeLimitM(input.sharedFiveHourM()), now);
        putQuota(workspaceId, agentId, SCOPE_SHARED, 0, "WEEKLY", normalizeLimitM(input.sharedWeeklyM()), now);
        putQuota(workspaceId, agentId, SCOPE_SHARED, 0, "MONTHLY", normalizeLimitM(input.sharedMonthlyM()), now);
        putQuota(workspaceId, agentId, SCOPE_USER, 0, "FIVE_HOUR", normalizeLimitM(input.userFiveHourM()), now);
        putQuota(workspaceId, agentId, SCOPE_USER, 0, "WEEKLY", normalizeLimitM(input.userWeeklyM()), now);
        putQuota(workspaceId, agentId, SCOPE_USER, 0, "MONTHLY", normalizeLimitM(input.userMonthlyM()), now);
    }

    private void putQuota(long workspaceId, long agentId, String scope, long userId, String windowType,
            BigDecimal limitM, Instant now) {
        if (limitM == null) {
            return;
        }
        AgentTokenQuotaRow row = new AgentTokenQuotaRow();
        row.workspaceId = workspaceId;
        row.agentProfileId = agentId;
        row.scope = scope;
        row.userId = userId;
        row.windowType = windowType;
        row.limitM = limitM;
        row.createdAt = now;
        row.updatedAt = now;
        quotaMapper.upsert(row);
    }

    private AgentQuotaView toQuotaView(List<AgentTokenQuotaRow> rows) {
        BigDecimal[] shared = new BigDecimal[3];
        BigDecimal[] user = new BigDecimal[3];
        for (AgentTokenQuotaRow row : rows) {
            if (row.userId == null || row.userId != 0) {
                continue;
            }
            int index = windowIndex(row.windowType);
            if (index < 0) {
                continue;
            }
            if (SCOPE_SHARED.equals(row.scope)) {
                shared[index] = row.limitM;
            } else if (SCOPE_USER.equals(row.scope)) {
                user[index] = row.limitM;
            }
        }
        return new AgentQuotaView(shared[0], shared[1], shared[2], user[0], user[1], user[2]);
    }

    private Map<String, Object> userQuotaSnapshot(long workspaceId, long agentId, long userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (AgentTokenQuotaRow row : quotaMapper.listUserOverrides(workspaceId, agentId)) {
            if (row.userId != null && row.userId == userId) {
                out.put(row.windowType, row.limitM);
            }
        }
        return out;
    }

    private static int windowIndex(String windowType) {
        for (int i = 0; i < WINDOWS.length; i++) {
            if (WINDOWS[i].equals(windowType)) {
                return i;
            }
        }
        return -1;
    }

    private static Map<String, Object> snapshot(AgentProfileRow row, List<AgentTokenQuotaRow> quotas) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", row.name);
        map.put("icon", row.icon);
        map.put("avatar", parseAvatar(row.avatarStyleJson));
        map.put("description", row.description);
        map.put("category", row.category);
        map.put("runtimeKind", row.runtimeKind == null ? NATIVE_RUNTIME : row.runtimeKind);
        map.put("systemPrompt", row.systemPrompt);
        map.put("promptTemplateId", row.promptTemplateId);
        map.put("promptVersionNo", row.promptVersionNo);
        map.put("promptVariables", PromptTemplateService.parseVariableValues(row.promptVariablesJson));
        map.put("modelProfileId", row.modelProfileId);
        map.put("skillKeys", parseSkillKeys(row.skillKeysJson));
        map.put("pluginKeys", parsePluginKeys(row.pluginKeysJson));
        map.put("knowledgeBaseKeys", parseKnowledgeBaseKeys(row.knowledgeBaseKeysJson));
        map.put("quota", quotaMap(quotas));
        map.put("isDefault", Boolean.TRUE.equals(row.isDefault));
        map.put("enabled", Boolean.TRUE.equals(row.enabled));
        return map;
    }

    private static Map<String, Object> quotaMap(List<AgentTokenQuotaRow> rows) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (AgentTokenQuotaRow row : rows) {
            if (row.userId == null || row.userId != 0) {
                continue;
            }
            map.put(row.scope + "." + row.windowType, row.limitM);
        }
        return map;
    }

    private AgentProfileView toView(AgentProfileRow row, List<AgentTokenQuotaRow> quotas) {
        return new AgentProfileView(row.id, row.name, row.description, row.systemPrompt,
                row.modelProfileId, Boolean.TRUE.equals(row.isDefault), Boolean.TRUE.equals(row.enabled),
                row.icon == null || row.icon.isBlank() ? DEFAULT_ICON : row.icon,
                parseAvatar(row.avatarStyleJson),
                row.category == null || row.category.isBlank() ? DEFAULT_CATEGORY : row.category,
                parseSkillKeys(row.skillKeysJson),
                row.runtimeKind == null || row.runtimeKind.isBlank() ? NATIVE_RUNTIME : row.runtimeKind,
                parsePluginKeys(row.pluginKeysJson),
                parseKnowledgeBaseKeys(row.knowledgeBaseKeysJson),
                toQuotaView(quotas),
                row.promptTemplateId,
                row.promptVersionNo,
                PromptTemplateService.parseVariableValues(row.promptVariablesJson));
    }

    /** 0 或负数视为清除引用（改回自定义提示词）。 */
    private static Long normalizePromptTemplateId(Long raw) {
        return raw == null || raw <= 0 ? null : raw;
    }

    private static Map<String, String> normalizePromptVariables(Map<String, String> raw) {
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
}
