package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 提示词模板库（ADR-0060）：模板 + 不可变版本 + 运行时变量/片段渲染。
 * 运行时生效的是「线上版本」（published_version），编辑只产生新的草稿版本，发布后才切换线上版本。
 */
public interface PromptTemplateApi {

    /** 模板变量声明；defaultValue 非空时绑定处可不填，required 且无默认值则绑定处必须提供值。 */
    record PromptVariable(String name, String label, String defaultValue, boolean required, String description) {}

    record PromptTemplateView(
            long id,
            String key,
            String name,
            String description,
            String category,
            List<String> tags,
            String content,
            List<PromptVariable> variables,
            int currentVersion,
            Integer publishedVersion,
            String publishedContent,
            long createdBy,
            Instant createdAt,
            Instant updatedAt) {}

    /** create/update 入参；key 创建后不可修改；changeNote 仅在有内容变化产生新版本时记入版本记录。 */
    record PromptTemplateInput(
            String key,
            String name,
            String description,
            String category,
            List<String> tags,
            String content,
            List<PromptVariable> variables,
            String changeNote) {}

    /** 绑定选择器用的轻量摘要。 */
    record PromptTemplateSummary(
            long id,
            String key,
            String name,
            String description,
            String category,
            List<String> tags,
            int currentVersion,
            Integer publishedVersion,
            List<PromptVariable> variables) {}

    record PromptVersionView(
            int versionNo,
            String content,
            List<PromptVariable> variables,
            String changeNote,
            boolean published,
            long createdBy,
            Instant createdAt) {}

    /** 引用方：type = AGENT / SCHEDULED_TASK / WEBHOOK / WORKFLOW / PROMPT_TEMPLATE。 */
    record PromptReference(String type, long id, String name, String detail, Integer versionNo) {}

    record PromptBuiltin(
            String key,
            String name,
            String description,
            String category,
            List<String> tags,
            String content,
            List<PromptVariable> variables,
            boolean installed) {}

    record PromptPreviewInput(
            String content,
            List<PromptVariable> variables,
            Map<String, String> values,
            Map<String, String> context) {}

    record PromptPreviewResult(String rendered, List<String> unresolved) {}

    PageResult<PromptTemplateView> list(long workspaceId, String keyword, String category, PageQuery query);

    PromptTemplateView get(long workspaceId, long id);

    List<PromptTemplateSummary> options(long workspaceId);

    PromptTemplateView create(long workspaceId, long userId, PromptTemplateInput input);

    PromptTemplateView update(long workspaceId, long userId, long id, PromptTemplateInput input);

    void delete(long workspaceId, long id);

    PageResult<PromptVersionView> versions(long workspaceId, long id, PageQuery query);

    PromptVersionView version(long workspaceId, long id, int versionNo);

    /** 把指定版本设为线上版本（运行时生效），不改动草稿内容。 */
    PromptTemplateView publish(long workspaceId, long id, int versionNo);

    /** 把指定版本内容恢复为新的草稿版本（currentVersion + 1），不改动线上版本。 */
    PromptTemplateView restore(long workspaceId, long userId, long id, int versionNo);

    List<PromptReference> references(long workspaceId, long id);

    /** 未保存草稿的试渲染（片段引用按工作区内已发布版本解析）。 */
    PromptPreviewResult preview(long workspaceId, PromptPreviewInput input);

    List<PromptBuiltin> builtinTemplates(long workspaceId);

    PromptTemplateView installBuiltin(long workspaceId, long userId, String key);

    /**
     * 渲染任意提示词文本：解析 {{变量}} 与 {{> 模板key}} 片段引用。
     * 解析顺序：显式 values → context（date/datetime/agent_name/user_name/input/previous/payload 等）→ 默认值；
     * 无法解析的占位符原样保留。
     */
    String renderText(long workspaceId, String text, Map<String, String> values, Map<String, String> context);

    /**
     * 按模板 ID 渲染：versionNo 为 null 时使用线上版本，否则使用指定版本快照；
     * 变量默认值取该版本变量声明，绑定处 values 覆盖默认值。
     */
    String renderTemplate(long workspaceId, Long templateId, Integer versionNo, Map<String, String> values,
            Map<String, String> context);

    /** 绑定/保存时校验：模板存在、版本存在、必填变量有值（或带默认值）。templateId 为 null/0 时不做任何事。 */
    void validateBinding(long workspaceId, Long templateId, Integer versionNo, Map<String, String> values);
}
