package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface AgentProfileApi {

    /** 每 Agent 的配额视图（单位 M，null=未配置/不限）；分共享与用户默认两套，均支持 5 小时/周/月窗口。 */
    record AgentQuotaView(BigDecimal sharedFiveHourM, BigDecimal sharedWeeklyM, BigDecimal sharedMonthlyM,
            BigDecimal userFiveHourM, BigDecimal userWeeklyM, BigDecimal userMonthlyM) {}

    /** 配额更新输入；传 null 表示保持原值，传对象则整体替换 6 个字段（字段 null/0 表示清除该窗口限额）。 */
    record AgentQuotaInput(BigDecimal sharedFiveHourM, BigDecimal sharedWeeklyM, BigDecimal sharedMonthlyM,
            BigDecimal userFiveHourM, BigDecimal userWeeklyM, BigDecimal userMonthlyM) {}

    /** Agent 动效头像外观（Bloub 预设值：形状 / 颜色 / 材质 / 表情）；缺省字段保存时回退默认。 */
    record AgentAvatar(String shape, String color, String material, String expression) {}

    /** 默认动效头像外观：蓝色圆形扁平、自然表情。 */
    static AgentAvatar defaultAvatar() {
        return new AgentAvatar("circle", "blue", "flat", "natural");
    }

    record AgentProfileView(long id, String name, String description, String systemPrompt,
            Long modelProfileId, boolean isDefault, boolean enabled, String icon, AgentAvatar avatar, String category,
            List<String> skillKeys, String runtimeKind, List<String> pluginKeys,
            List<String> knowledgeBaseKeys, AgentQuotaView quota,
            Long promptTemplateId, Integer promptVersionNo, java.util.Map<String, String> promptVariables) {
        public AgentProfileView {
            skillKeys = skillKeys == null ? List.of() : List.copyOf(skillKeys);
            runtimeKind = runtimeKind == null || runtimeKind.isBlank() ? "NATIVE" : runtimeKind;
            // pluginKeys / knowledgeBaseKeys 保持可空：null 表示不限制（全部已启用），[] 表示不授予任何
            pluginKeys = pluginKeys == null ? null : List.copyOf(pluginKeys);
            knowledgeBaseKeys = knowledgeBaseKeys == null ? null : List.copyOf(knowledgeBaseKeys);
            avatar = avatar == null ? AgentProfileApi.defaultAvatar() : avatar;
            quota = quota == null ? new AgentQuotaView(null, null, null, null, null, null) : quota;
            promptVariables = promptVariables == null ? java.util.Map.of() : java.util.Map.copyOf(promptVariables);
        }
    }

    /**
     * promptTemplateId：null=不修改（仅更新时）、0=清除引用改回自定义提示词、>0=引用提示词模板；
     * promptVersionNo 为 null 表示跟随模板线上版本；promptVariables 为绑定处变量值。
     */
    record AgentProfileInput(String name, String description, String systemPrompt,
            Long modelProfileId, Boolean isDefault, Boolean enabled, String icon, AgentAvatar avatar, String category,
            List<String> skillKeys, String runtimeKind, List<String> pluginKeys,
            List<String> knowledgeBaseKeys, AgentQuotaInput quota,
            Long promptTemplateId, Integer promptVersionNo, java.util.Map<String, String> promptVariables) {}

    record AgentTemplate(String key, String name, String icon, String category, String description,
            String systemPrompt, List<String> skillKeys) {
        public AgentTemplate {
            skillKeys = skillKeys == null ? List.of() : List.copyOf(skillKeys);
        }
    }

    /** Agent 配置版本摘要（ADR-0096）。 */
    record AgentVersionView(int versionNo, String changeNote, Long createdBy, Instant createdAt,
            boolean published, boolean canary) {}

    record AgentVersionDetailView(int versionNo, String snapshotJson, String changeNote, Long createdBy,
            Instant createdAt) {}

    record AgentVersionDiffItem(String field, String fromValue, String toValue) {}

    record AgentVersionDiffView(int fromVersionNo, int toVersionNo, List<AgentVersionDiffItem> changes) {}

    /**
     * 发布请求：versionNo 缺省为最新版本；gateDatasetId 非空时要求该评测集绑定本 Agent 且最近一次运行全部通过；
     * minToolAccuracy / maxInvalidToolRate（0~1）与 maxAvgSteps 为可选轨迹门禁阈值（ADR-0106），非空时最近一次运行轨迹指标必须达标。
     */
    record AgentPublishInput(Integer versionNo, Long gateDatasetId, Double minToolAccuracy,
            Double maxInvalidToolRate, Double maxAvgSteps) {}

    record AgentCanaryInput(Integer versionNo, Integer percent) {}

    record AgentReleaseView(long agentId, Integer publishedVersionNo, int latestVersionNo,
            Integer canaryVersionNo, int canaryPercent) {}

    /** 单用户配额覆盖（scope=USER, user_id>0），覆盖默认用户额度；未设置的窗口回退到用户默认额度。 */
    record UserQuotaView(long userId, BigDecimal fiveHourM, BigDecimal weeklyM, BigDecimal monthlyM) {}

    record UserQuotaInput(BigDecimal fiveHourM, BigDecimal weeklyM, BigDecimal monthlyM) {}

    PageResult<AgentProfileView> list(long workspaceId, PageQuery query);

    AgentProfileView get(long workspaceId, long id);

    List<AgentProfileView> listEnabled(long workspaceId);

    List<AgentTemplate> templates();

    AgentProfileView installTemplate(long workspaceId, String templateKey);

    AgentProfileView create(long workspaceId, AgentProfileInput input);

    AgentProfileView update(long workspaceId, long id, AgentProfileInput input);

    void delete(long workspaceId, long id);

    List<UserQuotaView> listUserQuotas(long workspaceId, long agentId);

    UserQuotaView saveUserQuota(long workspaceId, long agentId, long userId, UserQuotaInput input);

    void deleteUserQuota(long workspaceId, long agentId, long userId);

    // ---------- 版本化与发布（ADR-0096） ----------

    PageResult<AgentVersionView> listVersions(long workspaceId, long agentId, PageQuery query);

    AgentVersionDetailView getVersion(long workspaceId, long agentId, int versionNo);

    AgentVersionDiffView diffVersions(long workspaceId, long agentId, int fromVersionNo, int toVersionNo);

    AgentReleaseView release(long workspaceId, long agentId);

    AgentReleaseView publish(long workspaceId, long actorId, long agentId, AgentPublishInput input);

    AgentReleaseView setCanary(long workspaceId, long actorId, long agentId, AgentCanaryInput input);

    AgentProfileView rollback(long workspaceId, long actorId, long agentId, int versionNo);
}
