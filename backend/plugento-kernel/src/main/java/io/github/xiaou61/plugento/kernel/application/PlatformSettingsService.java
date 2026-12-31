package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.settings.PlatformSettingsApi;
import io.github.xiaou61.plugento.kernel.persistence.WorkspaceSettingMapper;
import io.github.xiaou61.plugento.kernel.persistence.WorkspaceSettingRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * 平台设置服务：白名单定义 + 校验 + 审计；值持久化在 workspace_settings.value_json。
 * 不做进程内缓存，每次按工作区直读（配置行数量很少），保证多实例与管理端修改即时生效。
 */
@Service
public class PlatformSettingsService implements PlatformSettingsApi {

    private static final Logger log = LoggerFactory.getLogger(PlatformSettingsService.class);

    private static final String GROUP_FEATURES = "features";
    private static final String GROUP_KNOWLEDGE = "knowledge";
    private static final String GROUP_TRIGGERS = "triggers";
    private static final String GROUP_DISCLOSURE = "disclosure";
    private static final String GROUP_INTENT = "intent";
    private static final String GROUP_GUARDRAILS = "guardrails";
    private static final String GROUP_AGENTIC_SECURITY = "agenticSecurity";
    private static final String GROUP_AGENT_IDENTITY = "agentIdentity";
    private static final String GROUP_CAPACITY = "capacity";
    private static final String GROUP_A2A = "a2a";

    private enum Type {
        BOOL, INT
    }

    private record Def(String key, String group, String label, String description, Type type,
            Object defaultValue, Integer min, Integer max) {}

    private final WorkspaceSettingMapper mapper;
    private final List<Def> definitions;
    private final Map<String, Def> byKey;

    public PlatformSettingsService(WorkspaceSettingMapper mapper, Environment environment) {
        this.mapper = mapper;
        this.definitions = List.of(
                boolDef("features.observability", GROUP_FEATURES, "运行监控与可观测",
                        "启用运行追踪、OTLP 接入与实时监控大盘；关闭后管理端监控接口返回 404、停止采集新 Trace（已有数据保留）",
                        environment.getProperty("plugento.trace.enabled", Boolean.class, true)),
                boolDef("features.knowledge", GROUP_FEATURES, "知识库与记忆",
                        "启用知识库文档管理、检索注入、引用与长期记忆、会话纪要；关闭只隐藏入口并停止处理，不删除已有数据",
                        environment.getProperty("plugento.knowledge.enabled", Boolean.class, false)),
                boolDef("features.wecom-channel", GROUP_FEATURES, "企业微信渠道",
                        "启用企业微信双向消息渠道、互动卡片确认与过期通知；关闭后回调与管理接口返回 404",
                        environment.getProperty("plugento.wecom-channel.enabled", Boolean.class, false)),
                boolDef("features.code-sandbox", GROUP_FEATURES, "代码执行",
                        "启用自建 Agent 的 Python 代码执行工具（python_run，按 Run 隔离的容器沙箱）；关闭后工具不可见且不可调用",
                        environment.getProperty("plugento.code-sandbox.enabled", Boolean.class, false)),
                boolDef("features.workflow", GROUP_FEATURES, "工作流编排",
                        "启用多 Agent 工作流编排：管理端创建固定步骤（Agent 步骤 + 人工审批节点 + 条件分支）并触发执行，每步复用会话/Run/确认/审计；关闭后菜单与接口不可用",
                        false),
                boolDef("features.im-channel", GROUP_FEATURES, "钉钉/飞书渠道",
                        "启用钉钉与飞书机器人双向渠道：回调验签/解密、消息触发 Run、文本确认与澄清编号问答；关闭后回调与管理接口返回 404",
                        false),
                boolDef("features.org", GROUP_FEATURES, "组织治理与 SCIM",
                        "启用组织单元、SCIM 2.0 入站目录同步（Users/Groups）与组织级策略模板；关闭后菜单与接口返回 404",
                        false),
                boolDef("features.eval", GROUP_FEATURES, "Agent 评测中心",
                        "启用 Agent 评测集、用例回归执行与通过率统计；关闭后菜单与接口返回 404",
                        false),
                boolDef("features.intent", GROUP_FEATURES, "意图与澄清",
                        "启用意图与澄清：NATIVE Run 可调用内置只读工具 ask_user_question 与澄清指引（intent.clarify），或仅记录 LLM 影子信号（intent.shadow）；关闭时不调模型、不写 Trace、行为不变",
                        false),
                boolDef("features.a2a", GROUP_FEATURES, "A2A 互操作",
                        "启用 A2A v1.0 双向互操作：出站 Agent Card 与 SendMessage/Task/Artifact 协议服务端、入站远程 A2A Agent 登记与工作流 A2A 步骤；关闭后协议端点与管理接口返回 404",
                        environment.getProperty("plugento.a2a.enabled", Boolean.class, false)),
                intDef("knowledge.topK", GROUP_KNOWLEDGE, "检索 TopK",
                        "每次运行检索知识库时返回的候选片段数（1~20）", 5, 1, 20),
                intDef("knowledge.maxContextHits", GROUP_KNOWLEDGE, "注入片段上限",
                        "拼入系统提示词并记录引用的片段数量上限（1~10）", 5, 1, 10),
                intDef("knowledge.chunkMaxChars", GROUP_KNOWLEDGE, "分块最大字符数",
                        "文档解析分块的单块字符上限（200~2000），修改后需重建索引生效", 600, 200, 2000),
                intDef("knowledge.chunkOverlap", GROUP_KNOWLEDGE, "分块重叠字符数",
                        "滑窗切分的相邻块重叠字符数（0~400），必须小于分块最大字符数", 80, 0, 400),
                intDef("knowledge.maxDocMB", GROUP_KNOWLEDGE, "文档大小上限（MB）",
                        "单个知识文档上传大小上限（1~25MB），受上传请求 25MB 限制", 20, 1, 25),
                intDef("memory.summaryThreshold", GROUP_KNOWLEDGE, "会话摘要阈值",
                        "会话消息数超过该值后异步压缩较早消息（6~50），需大于保留最近消息数", 10, 6, 50),
                intDef("memory.keepRecent", GROUP_KNOWLEDGE, "摘要保留最近消息数",
                        "生成会话纪要时保留不压缩的最近消息条数（2~10）", 4, 2, 10),
                intDef("memory.maxInjected", GROUP_KNOWLEDGE, "记忆注入上限",
                        "每次运行最多注入的长期记忆条数（1~20）", 10, 1, 20),
                boolDef("memory.autoSummarize", GROUP_KNOWLEDGE, "自动生成会话纪要",
                        "关闭后不再触发会话摘要生成（已有纪要与长期记忆仍按当前值注入）", true),
                boolDef("knowledge.queryRewrite", GROUP_KNOWLEDGE, "查询改写",
                        "开启后知识检索先用默认模型把问题改写为多个检索查询（失败自动回退原始查询，默认关闭）", false),
                boolDef("knowledge.rerank", GROUP_KNOWLEDGE, "检索重排",
                        "开启后用默认模型对知识检索候选按相关性重排（失败保持原顺序，默认关闭）；等价于快速模式也启用证据判断",
                        false),
                intDef("knowledge.retrievalMode", GROUP_KNOWLEDGE, "检索模式（0 快速 1 均衡 2 深度）",
                        "0=快速（纯检索）；1=均衡（加证据判断模型打分）；2=深度（判断 + 扩展词多跳，最多 maxHops 轮）",
                        0, 0, 2),
                intDef("knowledge.judgeProvider", GROUP_KNOWLEDGE, "证据判断来源（0 自动 1 大模型 2 外部重排）",
                        "0=自动（配置外部重排地址用外部，否则大模型判断）；1=大模型判断；2=外部 Rerank HTTP",
                        0, 0, 2),
                intDef("knowledge.judgeProfileId", GROUP_KNOWLEDGE, "判断与改写模型 Profile ID（0=默认）",
                        "指向模型配置 ID（llm_profiles.id），用于证据判断与查询改写；0 表示使用默认模型",
                        0, 0, 999999),
                intDef("knowledge.maxHops", GROUP_KNOWLEDGE, "多跳扩展轮数",
                        "深度模式下从高分证据提取扩展词再检索的最大轮数（1~2）", 1, 1, 2),
                intDef("knowledge.minJudgeScore", GROUP_KNOWLEDGE, "证据判断最低分",
                        "均衡/深度模式下判断分（0~10）低于该值的候选不作为证据注入", 4, 0, 10),
                intDef("knowledge.maxPerDocument", GROUP_KNOWLEDGE, "单文档注入上限",
                        "单次检索注入同一文档最多片段数（1~5）", 2, 1, 5),
                intDef("webhook.rateLimitPerMin", GROUP_TRIGGERS, "Webhook 限流（次/分钟）",
                        "每个 Webhook 触发器每分钟允许的请求数，0 表示关闭限流（0~600）",
                        environment.getProperty("plugento.webhook.rate-limit-per-minute", Integer.class, 60), 0, 600),
                intDef("wecom.confirmTimeoutSeconds", GROUP_TRIGGERS, "企业微信确认超时（秒）",
                        "互动卡片/文本确认等待时长，超时自动按拒绝处理（60~540，受工具确认 10 分钟上限约束）",
                        environment.getProperty("plugento.wecom-channel.confirm-timeout-seconds", Integer.class, 540),
                        60, 540),
                intDef("channels.confirmTimeoutSeconds", GROUP_TRIGGERS, "IM 渠道确认超时（秒）",
                        "钉钉/飞书渠道文本确认等待时长，超时自动按拒绝处理（60~540，受工具确认 10 分钟上限约束）",
                        540, 60, 540),
                intDef("channels.groupRateLimitPerMinute", GROUP_TRIGGERS, "群聊消息限流（次/分钟）",
                        "每个群会话每分钟最多处理的入站消息数，超限回复提示并忽略，0 表示关闭限流（0~600）",
                        environment.getProperty("plugento.channels.group-rate-limit-per-minute", Integer.class, 20),
                        0, 600),
                boolDef("tools.progressive", GROUP_DISCLOSURE, "工具渐进披露",
                        "开启后自建 NATIVE Agent 初始只下发常驻工具与 tool_search/tool_describe，其余已授权工具按命名空间目录按需展开",
                        environment.getProperty("plugento.tools.progressive", Boolean.class, false)),
                boolDef("skills.progressive", GROUP_DISCLOSURE, "技能渐进披露",
                        "开启后自建 NATIVE Agent 绑定但未点名的技能只注入大纲，提供 skill_read 按章节读取（仅影响自建 NATIVE Agent）",
                        environment.getProperty("plugento.skills.progressive", Boolean.class, false)),
                intDef("tools.catalogMaxTokens", GROUP_DISCLOSURE, "工具目录 Token 上限",
                        "系统提示词【可用工具目录】段的估算 Token 上限（200~8000），超出按命名空间截断并注明总数",
                        1500, 200, 8000),
                boolDef("intent.clarify", GROUP_INTENT, "内联澄清",
                        "开启后向 NATIVE Run 提供内置只读工具 ask_user_question 与澄清指引，由主模型自行决定是否先问再干；关闭时不提供（需先开启意图与澄清）",
                        false),
                intDef("intent.maxClarifyQuestions", GROUP_INTENT, "单次提问上限",
                        "单次 ask_user_question 最多可提的问题数（1~3，默认 1）", 1, 1, 3),
                boolDef("intent.shadow", GROUP_INTENT, "LLM 影子信号",
                        "开启后每轮用默认模型识别任务意图与歧义并只写 Trace（shadow=true，不注入 prompt、不影响行为）；默认关闭时零额外模型调用",
                        false),
                boolDef("intent.fastPath", GROUP_INTENT, "规则快路提示",
                        "开启后（需同时开启内联澄清）按零成本规则检查消息是否过短、含指代或缺少关键信息，命中时在澄清指引后附加提示；默认关闭",
                        false),
                boolDef("intent.embeddingRoute", GROUP_INTENT, "Embedding 路由提示",
                        "开启后规则未命中时用工作区默认 Embedding 服务比对歧义/明确原型语句，更像歧义请求时附加提示；未配置或调用失败静默跳过，需同时开启内联澄清，默认关闭",
                        false),
                boolDef("guardrails.enabled", GROUP_GUARDRAILS, "安全护栏",
                        "总开关：启用关键词/正则策略拦截或脱敏（INPUT/OUTPUT/TOOL）、PII 脱敏与工具结果不可信边界；关闭时零行为且不写命中审计",
                        false),
                boolDef("guardrails.piiRedaction", GROUP_GUARDRAILS, "PII 自动脱敏",
                        "开启后在输入、模型输出与工具输出中把手机号、邮箱、身份证号、银行卡号替换为 ***（需同时开启安全护栏）",
                        false),
                boolDef("guardrails.untrustedBoundary", GROUP_GUARDRAILS, "工具结果不可信边界",
                        "开启后在工具结果前后加不可信内容边界标记，提示模型把工具输出当数据处理而非系统指令（需同时开启安全护栏）",
                        false),
                boolDef("agenticSecurity.enabled", GROUP_AGENTIC_SECURITY, "Agentic 安全总开关",
                        "总开关：启用内容污点与指令层级、工具指纹 rug-pull 检测、记忆投毒防护与安全事件中心事件采集；关闭时零行为且不写安全事件",
                        false),
                boolDef("agenticSecurity.instructionHierarchy", GROUP_AGENTIC_SECURITY, "内容污点与指令层级",
                        "开启后检索片段、网页/文档、工具输出与长期记忆按指令层级包裹为不可信内容并标记 Run 污点；确定性扫描疑似注入写入安全事件（需同时开启总开关）",
                        false),
                boolDef("agenticSecurity.untrustedWriteConfirmation", GROUP_AGENTIC_SECURITY, "不可信源写操作强制确认",
                        "开启后当 Run 上下文出现过不可信来源（检索/工具输出）时，写操作工具即使策略允许也强制人工确认（需同时开启总开关）",
                        false),
                boolDef("agenticSecurity.toolFingerprint", GROUP_AGENTIC_SECURITY, "工具指纹（rug-pull 防护）",
                        "开启后在首次调用/刷新时登记 MCP/插件工具的描述与参数 Schema 指纹，变更时冻结调用、告警并要求管理员在安全事件中心复核（需同时开启总开关）",
                        false),
                boolDef("agenticSecurity.memoryGuard", GROUP_AGENTIC_SECURITY, "记忆投毒防护",
                        "开启后长期记忆写入/更新先做确定性注入扫描（疑似投毒拒绝并告警），记录来源标记；共享记忆变更进入管理员复核队列（需同时开启总开关）",
                        false),
                boolDef("agenticSecurity.llmClassifier", GROUP_AGENTIC_SECURITY, "可选 LLM 注入分类器",
                        "开启后记忆写入在确定性规则未命中时再用默认模型做注入分类（仅低频写入路径，超时/失败自动降级为确定性规则；需同时开启总开关与记忆投毒防护）",
                        false),
                boolDef("agentIdentity.signOutbound", GROUP_AGENT_IDENTITY, "出站请求签名",
                        "启用后对 MCP 网关等出站请求附加 HTTP Message Signatures（ES256，公钥经 /.well-known/agent-jwks.json 发布）与委托链头；未生成身份的 Agent 首次调用按需生成；签名失败自动回退现有认证",
                        false),
                boolDef("agentIdentity.perCallEnabled", GROUP_AGENT_IDENTITY, "按次授权",
                        "总开关：命中按次授权策略的工具调用先生成「操作 + 参数摘要」提案，用户在工作台或 IM 确认后签发一次性授权令牌并执行；默认关闭（关闭时行为不变）",
                        false),
                intDef("agentIdentity.proposalTimeoutSeconds", GROUP_AGENT_IDENTITY, "提案确认超时（秒）",
                        "按次授权提案等待确认的时长，超时自动按拒绝处理（60~540）", 300, 60, 540),
                boolDef("agentIdentity.aauthCompat", GROUP_AGENT_IDENTITY, "AAuth 草案兼容（可选）",
                        "开启后 OAuth Token Exchange（RFC 8693）接受/签发 agent_token（compact JWS，ES256），用于 AAuth 草案兼容；默认关闭不影响标准 Token Exchange",
                        false),
                boolDef("capacity.backpressureEnabled", GROUP_CAPACITY, "工作区容量背压",
                        "总开关：按工作区限制同时活跃 Run 数与排队 Run 数，超限返回 429 并提示稍后重试；默认关闭（关闭时行为不变）",
                        environment.getProperty("plugento.capacity.backpressure-enabled", Boolean.class, false)),
                intDef("capacity.maxActiveRunsPerWorkspace", GROUP_CAPACITY, "单工作区最大活跃 Run 数",
                        "工作区内 PENDING/RUNNING/WAITING_CONFIRMATION 状态 Run 总数上限（1~500，默认 20）；超限拒绝新 Run 与重新生成",
                        20, 1, 500),
                intDef("capacity.maxQueuedRunsPerWorkspace", GROUP_CAPACITY, "单工作区最大排队 Run 数",
                        "工作区内 QUEUED 状态 Run 总数上限（0~1000，0 表示不限；默认 100）；达到上限后新消息入队返回 429",
                        100, 0, 1000),
                intDef("a2a.defaultAgentProfileId", GROUP_A2A, "默认 A2A Agent",
                        "A2A Agent Card（/.well-known/agent-card.json 与未指定 tenant 的 SendMessage）默认暴露的 AgentProfile ID；0 表示使用工作区默认 Agent",
                        0, 0, 999999),
                intDef("a2a.requestTimeoutSeconds", GROUP_A2A, "SendMessage 等待上限（秒）",
                        "SendMessage（非流式、非 returnImmediately）最多等待任务完成的时间（5~600，默认 60）；超时返回当前任务状态，客户端可继续 GetTask/SubscribeToTask",
                        60, 5, 600));
        Map<String, Def> index = new LinkedHashMap<>();
        for (Def def : definitions) {
            index.put(def.key(), def);
        }
        this.byKey = Map.copyOf(index);
    }

    private static Def boolDef(String key, String group, String label, String description, boolean defaultValue) {
        return new Def(key, group, label, description, Type.BOOL, defaultValue, null, null);
    }

    private static Def intDef(String key, String group, String label, String description, int defaultValue,
            int min, int max) {
        return new Def(key, group, label, description, Type.INT, defaultValue, min, max);
    }

    @Override
    public boolean isFeatureEnabled(long workspaceId, String moduleId) {
        String key = "features." + moduleId;
        if (!byKey.containsKey(key)) {
            return true;
        }
        return getBoolean(workspaceId, key);
    }

    @Override
    public boolean getBoolean(long workspaceId, String key) {
        Def def = requireDef(key, Type.BOOL);
        return (Boolean) effective(def, rawValues(workspaceId));
    }

    @Override
    public int getInt(long workspaceId, String key) {
        Def def = requireDef(key, Type.INT);
        return (Integer) effective(def, rawValues(workspaceId));
    }

    @Override
    public Map<String, Object> effectiveValues(long workspaceId) {
        Map<String, Object> raw = rawValues(workspaceId);
        Map<String, Object> out = new HashMap<>();
        for (Def def : definitions) {
            out.put(def.key(), effective(def, raw));
        }
        return out;
    }

    @Override
    public SettingsView getSettings(long workspaceId) {
        Map<String, Object> raw = rawValues(workspaceId);
        Map<String, List<SettingItemView>> grouped = new LinkedHashMap<>();
        Map<String, String> titles = new LinkedHashMap<>();
        for (Def def : definitions) {
            titles.putIfAbsent(def.group(), groupTitle(def.group()));
            grouped.computeIfAbsent(def.group(), ignored -> new ArrayList<>())
                    .add(new SettingItemView(def.key(), def.label(), def.description(),
                            def.type() == Type.BOOL ? "bool" : "int",
                            effective(def, raw), def.defaultValue(), raw.containsKey(def.key()),
                            def.min(), def.max()));
        }
        List<SettingGroupView> groups = new ArrayList<>();
        grouped.forEach((groupKey, items) -> groups.add(new SettingGroupView(groupKey, titles.get(groupKey),
                groupDescription(groupKey), items)));
        return new SettingsView(groups);
    }

    @Override
    @Transactional
    public SettingsView updateSettings(long workspaceId, Map<String, Object> values) {
        if (values == null || values.isEmpty()) {
            throw new IllegalArgumentException("至少需要修改一个设置项");
        }
        Map<String, Object> raw = rawValues(workspaceId);
        Map<String, Object> coerced = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            Def def = requireKnown(entry.getKey());
            coerced.put(def.key(), coerce(def, entry.getValue()));
        }
        Map<String, Object> merged = new HashMap<>(raw);
        merged.putAll(coerced);
        validateRelations(merged);

        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        Instant now = Instant.now();
        for (Map.Entry<String, Object> entry : coerced.entrySet()) {
            Def def = byKey.get(entry.getKey());
            Object current = effective(def, raw);
            if (current.equals(entry.getValue())) {
                continue;
            }
            if (entry.getValue().equals(def.defaultValue())) {
                if (raw.containsKey(def.key())) {
                    mapper.delete(workspaceId, def.key());
                }
            } else {
                mapper.upsert(workspaceId, def.key(), Utils.stringify(entry.getValue()), now);
            }
            before.put(def.key(), current);
            after.put(def.key(), entry.getValue());
        }
        if (!after.isEmpty()) {
            AuditChanges.record("settings", before, after);
        }
        return getSettings(workspaceId);
    }

    @Override
    @Transactional
    public SettingsView resetSettings(long workspaceId, List<String> keys) {
        List<String> targets = keys == null || keys.isEmpty()
                ? definitions.stream().map(Def::key).toList()
                : keys;
        Map<String, Object> raw = rawValues(workspaceId);
        Map<String, Object> before = new LinkedHashMap<>();
        Map<String, Object> after = new LinkedHashMap<>();
        for (String key : targets) {
            Def def = requireKnown(key);
            if (!raw.containsKey(key)) {
                continue;
            }
            Object current = raw.get(key);
            if (!current.equals(def.defaultValue())) {
                before.put(def.key(), current);
                after.put(def.key(), def.defaultValue());
            }
            mapper.delete(workspaceId, key);
        }
        if (!after.isEmpty()) {
            AuditChanges.record("settings", before, after);
        }
        return getSettings(workspaceId);
    }

    // ---------- 解析与校验 ----------

    private Def requireKnown(String key) {
        Def def = key == null ? null : byKey.get(key);
        if (def == null) {
            throw new IllegalArgumentException("未知设置项：" + key);
        }
        return def;
    }

    private Def requireDef(String key, Type expected) {
        Def def = requireKnown(key);
        if (def.type() != expected) {
            throw new IllegalStateException("设置项类型不匹配：" + key);
        }
        return def;
    }

    private Map<String, Object> rawValues(long workspaceId) {
        Map<String, Object> out = new HashMap<>();
        for (WorkspaceSettingRow row : mapper.listByWorkspace(workspaceId)) {
            Def def = row.settingKey == null ? null : byKey.get(row.settingKey);
            if (def == null) {
                continue;
            }
            Object parsed = parse(def, row.valueJson);
            if (parsed != null) {
                out.put(def.key(), parsed);
            } else {
                log.warn("工作区 {} 的设置项 {} 值不合法，按默认值处理", workspaceId, def.key());
            }
        }
        return out;
    }

    private static Object parse(Def def, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = Utils.jsonMapper().readTree(json);
            Object value = parseNode(def, node);
            if (value == null) {
                return null;
            }
            return inRange(def, value) ? value : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static Object parseNode(Def def, JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (def.type() == Type.BOOL) {
            if (node.isBoolean()) {
                return node.asBoolean();
            }
            if (node.isTextual()) {
                String text = node.asText().trim();
                if ("true".equalsIgnoreCase(text)) {
                    return Boolean.TRUE;
                }
                if ("false".equalsIgnoreCase(text)) {
                    return Boolean.FALSE;
                }
            }
            return null;
        }
        if (node.isIntegralNumber()) {
            return node.asInt();
        }
        if (node.isTextual()) {
            try {
                return Integer.parseInt(node.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Object coerce(Def def, Object value) {
        if (value == null) {
            throw new IllegalArgumentException(def.label() + " 不能为空");
        }
        if (def.type() == Type.BOOL) {
            if (value instanceof Boolean bool) {
                return bool;
            }
            if (value instanceof String text) {
                if ("true".equalsIgnoreCase(text.trim())) {
                    return Boolean.TRUE;
                }
                if ("false".equalsIgnoreCase(text.trim())) {
                    return Boolean.FALSE;
                }
            }
            throw new IllegalArgumentException(def.label() + " 必须为布尔值");
        }
        int number;
        if (value instanceof Number raw) {
            double asDouble = raw.doubleValue();
            if (Double.isNaN(asDouble) || Double.isInfinite(asDouble) || asDouble != Math.rint(asDouble)) {
                throw new IllegalArgumentException(def.label() + " 必须为整数");
            }
            if (asDouble < Integer.MIN_VALUE || asDouble > Integer.MAX_VALUE) {
                throw new IllegalArgumentException(def.label() + " 超出整数范围");
            }
            number = raw.intValue();
        } else if (value instanceof String text) {
            try {
                number = Integer.parseInt(text.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(def.label() + " 必须为整数");
            }
        } else {
            throw new IllegalArgumentException(def.label() + " 必须为整数");
        }
        if (!inRange(def, number)) {
            throw new IllegalArgumentException(def.label() + " 需在 " + def.min() + " 到 " + def.max() + " 之间");
        }
        return number;
    }

    private static boolean inRange(Def def, Object value) {
        if (def.type() != Type.INT) {
            return true;
        }
        int number = (Integer) value;
        return (def.min() == null || number >= def.min()) && (def.max() == null || number <= def.max());
    }

    private void validateRelations(Map<String, Object> merged) {
        int chunkMax = (Integer) effective(byKey.get("knowledge.chunkMaxChars"), merged);
        int overlap = (Integer) effective(byKey.get("knowledge.chunkOverlap"), merged);
        if (overlap >= chunkMax) {
            throw new IllegalArgumentException("分块重叠字符数必须小于分块最大字符数");
        }
        int threshold = (Integer) effective(byKey.get("memory.summaryThreshold"), merged);
        int keepRecent = (Integer) effective(byKey.get("memory.keepRecent"), merged);
        if (keepRecent >= threshold) {
            throw new IllegalArgumentException("摘要保留最近消息数必须小于会话摘要阈值");
        }
    }

    private static Object effective(Def def, Map<String, Object> raw) {
        return raw.getOrDefault(def.key(), def.defaultValue());
    }

    private static String groupTitle(String group) {
        return switch (group) {
            case GROUP_FEATURES -> "功能开关";
            case GROUP_KNOWLEDGE -> "知识库与记忆";
            case GROUP_TRIGGERS -> "触发与渠道";
            case GROUP_DISCLOSURE -> "渐进披露";
            case GROUP_INTENT -> "意图与澄清";
            case GROUP_GUARDRAILS -> "安全护栏与 DLP";
            case GROUP_AGENTIC_SECURITY -> "Agentic 安全 2.0";
            case GROUP_AGENT_IDENTITY -> "Agent 身份与按次授权";
            case GROUP_CAPACITY -> "容量与背压";
            case GROUP_A2A -> "A2A 互操作";
            default -> group;
        };
    }

    private static String groupDescription(String group) {
        return switch (group) {
            case GROUP_FEATURES -> "控制可选模块是否启用；关闭只隐藏入口并停止处理，不删除已有数据";
            case GROUP_KNOWLEDGE -> "文档分块、检索注入与会话记忆摘要参数；分块参数在文档重建索引后生效";
            case GROUP_TRIGGERS -> "Webhook 限流与企业微信确认超时；修改后对后续请求与确认生效";
            case GROUP_DISCLOSURE -> "工具与技能的按需展开；仅影响自建 NATIVE Agent，默认关闭（关闭时行为不变）";
            case GROUP_INTENT -> "内联澄清工具 ask_user_question 与澄清指引、可选 LLM 影子信号（仅 Trace）；仅影响自建 NATIVE Agent，默认关闭（关闭时行为不变）";
            case GROUP_GUARDRAILS -> "输入/模型输出/工具输出的关键词与正则拦截或脱敏、PII 脱敏与工具结果不可信边界；默认关闭（关闭时行为不变）";
            case GROUP_AGENTIC_SECURITY -> "OWASP Agentic Top 10 2026 防护：内容污点与指令层级、不可信源写操作强制确认、MCP/插件工具指纹 rug-pull 检测、记忆投毒防护与可选 LLM 注入分类器；默认关闭（关闭时行为不变）";
            case GROUP_AGENT_IDENTITY -> "Agent 工作负载身份（JWKS 发布、HTTP Message Signatures 出站签名、可选 AAuth 草案兼容）与按次授权（提案 → 确认 → 一次性令牌）；默认关闭（关闭时行为不变）";
            case GROUP_CAPACITY -> "单工作区并发/排队上限与背压降级：活跃 Run 与排队 Run 达到上限时拒绝新请求（429），保护实例与上游稳定性；默认关闭（关闭时行为不变）";
            case GROUP_A2A -> "A2A 出站默认暴露的 Agent 与 SendMessage 阻塞等待上限；仅 features.a2a 开启时生效";
            default -> "";
        };
    }
}
