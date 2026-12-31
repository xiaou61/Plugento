package io.github.xiaou61.plugento.kernel.api.admin;

import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 技能管理：合并插件贡献的技能与工作区自定义技能（存 skills 表）；支持 Agent Skills（SKILL.md）导入导出（ADR-0102）。 */
public interface SkillAdminApi {

    record SkillAdminView(
            Long id,
            String key,
            String name,
            String description,
            String promptMd,
            boolean enabled,
            boolean builtin,
            Instant createdAt,
            /** 来源：plugin / local / template / import。 */
            String source,
            /** 信任等级：official（插件内置）/ local（本地与模板）/ community（导入未验证）。 */
            String trustLevel,
            String license,
            String compatibility,
            Map<String, String> metadata,
            List<String> allowedTools,
            String contentHash) {}

    record SkillAdminInput(
            String key,
            String name,
            String description,
            String promptMd,
            Boolean enabled) {}

    record SkillTemplate(
            String key,
            String name,
            String description,
            String promptMd,
            boolean installed) {}

    record SkillFileInput(String path, String content) {}

    /** SKILL.md 导入请求：三选一（单文件 content / 目录 files / zip 包 zipBase64）。 */
    record SkillImportInput(
            String fileName,
            String content,
            List<SkillFileInput> files,
            String zipBase64) {}

    record SkillImportResult(
            SkillAdminView skill,
            List<String> ignoredFiles,
            List<String> warnings) {}

    /** 导出的标准 SKILL.md 包（zip）：fileName 形如 &lt;name&gt;.zip。 */
    record SkillExport(String fileName, byte[] content) {}

    PageResult<SkillAdminView> list(long workspaceId, PageQuery query);

    List<SkillTemplate> templates(long workspaceId);

    SkillAdminView installTemplate(long workspaceId, String key);

    SkillAdminView create(long workspaceId, SkillAdminInput input);

    SkillAdminView update(long workspaceId, long id, SkillAdminInput input);

    void delete(long workspaceId, long id);

    /** 导入标准 SKILL.md（单文件/目录/zip）为自定义技能，source=import、trustLevel=community。 */
    SkillImportResult importSkill(long workspaceId, SkillImportInput input);

    /** 导出自定义技能为标准 SKILL.md 包（zip，内含 &lt;name&gt;/SKILL.md）。 */
    SkillExport exportSkillPackage(long workspaceId, long id);
}
