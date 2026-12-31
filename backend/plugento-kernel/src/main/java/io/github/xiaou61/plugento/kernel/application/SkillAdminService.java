package io.github.xiaou61.plugento.kernel.application;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.SkillAdminApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.api.common.PageQuery;
import io.github.xiaou61.plugento.kernel.api.common.PageResult;
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import io.github.xiaou61.plugento.kernel.persistence.SkillMapper;
import io.github.xiaou61.plugento.kernel.persistence.SkillRow;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SkillAdminService implements SkillAdminApi {

    private static final String SOURCE_PLUGIN = "plugin";
    private static final String SOURCE_LOCAL = "local";
    private static final String SOURCE_TEMPLATE = "template";
    private static final String SOURCE_IMPORT = "import";
    private static final String TRUST_OFFICIAL = "official";
    private static final String TRUST_LOCAL = "local";
    private static final String TRUST_COMMUNITY = "community";
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    private record TemplateDef(String key, String name, String description, String promptMd) {}

    private static final List<TemplateDef> TEMPLATES = List.of(
            new TemplateDef("meeting-minutes", "会议纪要整理",
                    "把零散会议记录整理为议题、结论、待办与负责人",
                    "请将以下会议记录整理为结构化纪要：按「议题 / 结论 / 待办事项 / 负责人 / 截止时间」分段输出；"
                            + "未明确的信息标注「待确认」，不要自行编造。"),
            new TemplateDef("weekly-report", "周报生成",
                    "根据本周工作要点生成结构化周报",
                    "请根据用户提供的工作要点生成周报，分为「本周完成 / 关键进展 / 问题与风险 / 下周计划」四部分，"
                            + "语言简洁、结果可量化。"),
            new TemplateDef("data-cleaning", "表格数据清洗",
                    "指导清洗表格中的空值、重复值与格式问题",
                    "处理表格类任务时，先检查列结构与数据质量问题（空值、重复、格式不一致、异常值），"
                            + "再输出清洗方案并确认后再写入结果文件。"),
            new TemplateDef("email-polish", "商务邮件润色",
                    "将草稿润色为专业、简洁的商务邮件",
                    "请把用户提供的邮件草稿润色为专业简洁的商务邮件，保留事实信息，不得新增承诺；"
                            + "输出主题、正文、结尾三部分。"),
            new TemplateDef("contract-review", "合同要点审阅",
                    "提取合同关键条款、风险点与待确认事项",
                    "请审阅合同文本，提取主体、金额、期限、违约责任、付款方式等关键条款，"
                            + "列出潜在风险与需要法务确认的事项，不提供法律结论性保证。"));

    private final SkillMapper mapper;
    private final ExtensionManager extensionManager;

    public SkillAdminService(SkillMapper mapper, ExtensionManager extensionManager) {
        this.mapper = mapper;
        this.extensionManager = extensionManager;
    }

    @Override
    public PageResult<SkillAdminView> list(long workspaceId, PageQuery query) {
        List<SkillAdminView> all = new ArrayList<>();
        for (ExtensionManager.PluginSkill skill : extensionManager.skills()) {
            all.add(new SkillAdminView(null, skill.key(), skill.name(), skill.description(),
                    skill.prompt(), true, true, null,
                    SOURCE_PLUGIN, TRUST_OFFICIAL, null, null, Map.of(), List.of(),
                    Utils.sha256Hex(skill.prompt() == null ? "" : skill.prompt())));
        }
        for (SkillRow row : mapper.listByWorkspace(workspaceId)) {
            boolean duplicate = all.stream().anyMatch(view -> view.key().equals(row.skillKey));
            if (!duplicate) {
                all.add(toView(row));
            }
        }
        return PageResult.slice(all, query);
    }

    @Override
    public List<SkillTemplate> templates(long workspaceId) {
        List<SkillTemplate> out = new ArrayList<>();
        for (TemplateDef template : TEMPLATES) {
            boolean installed = extensionManager.findSkill(template.key()).isPresent()
                    || mapper.findByKey(workspaceId, template.key()).isPresent();
            out.add(new SkillTemplate(template.key(), template.name(), template.description(),
                    template.promptMd(), installed));
        }
        return out;
    }

    @Override
    @Transactional
    public SkillAdminView installTemplate(long workspaceId, String key) {
        TemplateDef template = TEMPLATES.stream()
                .filter(item -> item.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("技能模板不存在：" + key));
        if (extensionManager.findSkill(key).isPresent() || mapper.findByKey(workspaceId, key).isPresent()) {
            throw new IllegalArgumentException("技能已存在：" + key);
        }
        SkillRow row = new SkillRow();
        row.workspaceId = workspaceId;
        row.skillKey = template.key();
        row.name = template.name();
        row.description = template.description();
        row.promptMd = template.promptMd();
        row.enabled = true;
        row.createdAt = Instant.now();
        row.source = SOURCE_TEMPLATE;
        row.trustLevel = TRUST_LOCAL;
        row.contentHash = Utils.sha256Hex(template.promptMd());
        mapper.insert(row);
        AuditChanges.record(null, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public SkillAdminView create(long workspaceId, SkillAdminInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        String key = input.key() == null ? "" : input.key().trim();
        String name = input.name() == null ? "" : input.name().trim();
        String prompt = input.promptMd() == null ? "" : input.promptMd();
        if (!KEY_PATTERN.matcher(key).matches()) {
            throw new IllegalArgumentException("技能 Key 只能由小写字母、数字和连字符组成");
        }
        if (name.isBlank()) {
            throw new IllegalArgumentException("技能名称不能为空");
        }
        if (prompt.isBlank()) {
            throw new IllegalArgumentException("技能提示词不能为空");
        }
        if (extensionManager.findSkill(key).isPresent()) {
            throw new IllegalArgumentException("插件已提供同名技能：" + key);
        }
        if (mapper.findByKey(workspaceId, key).isPresent()) {
            throw new IllegalArgumentException("技能 Key 已存在：" + key);
        }
        SkillRow row = new SkillRow();
        row.workspaceId = workspaceId;
        row.skillKey = key;
        row.name = name;
        row.description = input.description() == null ? "" : input.description().trim();
        row.promptMd = prompt;
        row.enabled = input.enabled() == null || input.enabled();
        row.createdAt = Instant.now();
        row.source = SOURCE_LOCAL;
        row.trustLevel = TRUST_LOCAL;
        row.contentHash = Utils.sha256Hex(prompt);
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("技能 Key 已存在：" + key);
        }
        AuditChanges.record(null, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public SkillAdminView update(long workspaceId, long id, SkillAdminInput input) {
        SkillRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("技能不存在"));
        Map<String, Object> before = snapshot(row);
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (input.key() != null && !input.key().isBlank() && !input.key().trim().equals(row.skillKey)) {
            String key = input.key().trim();
            if (!KEY_PATTERN.matcher(key).matches()) {
                throw new IllegalArgumentException("技能 Key 只能由小写字母、数字和连字符组成");
            }
            if (extensionManager.findSkill(key).isPresent() || mapper.findByKey(workspaceId, key).isPresent()) {
                throw new IllegalArgumentException("技能 Key 已存在：" + key);
            }
            row.skillKey = key;
        }
        if (input.name() != null && !input.name().isBlank()) {
            row.name = input.name().trim();
        }
        if (input.description() != null) {
            row.description = input.description().trim();
        }
        if (input.promptMd() != null && !input.promptMd().isBlank()) {
            row.promptMd = input.promptMd();
            row.contentHash = Utils.sha256Hex(row.promptMd);
        }
        if (input.enabled() != null) {
            row.enabled = input.enabled();
        }
        try {
            mapper.update(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("技能 Key 已存在：" + row.skillKey);
        }
        AuditChanges.record(before, snapshot(row));
        return toView(row);
    }

    @Override
    @Transactional
    public void delete(long workspaceId, long id) {
        SkillRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("技能不存在"));
        Map<String, Object> before = snapshot(row);
        if (mapper.delete(id, workspaceId) == 0) {
            throw new NotFoundException("技能不存在");
        }
        AuditChanges.record(before, null);
    }

    @Override
    @Transactional
    public SkillImportResult importSkill(long workspaceId, SkillImportInput input) {
        if (input == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        boolean hasContent = input.content() != null && !input.content().isBlank();
        boolean hasFiles = input.files() != null && !input.files().isEmpty();
        boolean hasZip = input.zipBase64() != null && !input.zipBase64().isBlank();
        int sources = (hasContent ? 1 : 0) + (hasFiles ? 1 : 0) + (hasZip ? 1 : 0);
        if (sources == 0) {
            throw new IllegalArgumentException("请提供 SKILL.md 内容、目录文件列表或 zip 包（三选一）");
        }
        if (sources > 1) {
            throw new IllegalArgumentException("导入请求只能提供一种来源（content / files / zipBase64 三选一）");
        }
        SkillPackage.Extraction extraction;
        if (hasZip) {
            byte[] zipBytes;
            try {
                zipBytes = Base64.getMimeDecoder().decode(input.zipBase64());
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("zipBase64 不是合法的 Base64 编码");
            }
            extraction = SkillPackage.fromZip(zipBytes);
        } else if (hasFiles) {
            List<SkillPackage.SkillFile> files = new ArrayList<>();
            for (SkillFileInput file : input.files()) {
                if (file != null) {
                    files.add(new SkillPackage.SkillFile(file.path(), file.content()));
                }
            }
            extraction = SkillPackage.fromFiles(files);
        } else {
            extraction = SkillPackage.fromMarkdown(input.content());
        }

        SkillMarkdown.ParsedSkill parsed = extraction.skill();
        String key = parsed.name();
        if (extensionManager.findSkill(key).isPresent() || mapper.findByKey(workspaceId, key).isPresent()) {
            throw new IllegalArgumentException("技能已存在：" + key + "（请先删除同名技能再导入）");
        }
        SkillRow row = new SkillRow();
        row.workspaceId = workspaceId;
        row.skillKey = key;
        row.name = key;
        row.description = parsed.description();
        row.promptMd = parsed.body();
        row.enabled = true;
        row.createdAt = Instant.now();
        row.source = SOURCE_IMPORT;
        row.trustLevel = TRUST_COMMUNITY;
        row.license = parsed.license();
        row.compatibility = parsed.compatibility();
        row.metadataJson = parsed.metadata().isEmpty() ? null : Utils.stringify(parsed.metadata());
        row.allowedTools = parsed.allowedTools().isEmpty() ? null : String.join(" ", parsed.allowedTools());
        row.contentHash = Utils.sha256Hex(parsed.body());
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("技能已存在：" + key);
        }
        AuditChanges.record(null, snapshot(row));

        List<String> warnings = new ArrayList<>();
        if (!parsed.allowedTools().isEmpty()) {
            warnings.add("allowed-tools 仅作为技能声明保存与展示，Plugento 中不授予工具权限（工具权限仍由插件与策略决定）");
        }
        if (row.promptMd.lines().count() > 500) {
            warnings.add("技能正文超过 500 行，建议精简主文件（渐进披露建议主文件 <500 行）");
        }
        return new SkillImportResult(toView(row), extraction.ignoredFiles(), warnings);
    }

    @Override
    public SkillExport exportSkillPackage(long workspaceId, long id) {
        SkillRow row = mapper.findById(id, workspaceId)
                .orElseThrow(() -> new NotFoundException("技能不存在"));
        Map<String, String> metadata = parseMetadataJson(row.metadataJson);
        List<String> allowedTools = row.allowedTools == null || row.allowedTools.isBlank()
                ? List.of() : List.of(row.allowedTools.trim().split("\\s+"));
        String description = row.description == null || row.description.isBlank()
                ? row.name : row.description.trim();
        if (description.length() > SkillMarkdown.MAX_DESCRIPTION_LENGTH) {
            description = Utils.truncate(description, SkillMarkdown.MAX_DESCRIPTION_LENGTH);
        }
        String license = row.license == null || row.license.isBlank() ? null : row.license.trim();
        if (license != null && license.length() > SkillMarkdown.MAX_LICENSE_LENGTH) {
            license = Utils.truncate(license, SkillMarkdown.MAX_LICENSE_LENGTH);
        }
        String compatibility = row.compatibility == null || row.compatibility.isBlank()
                ? null : row.compatibility.trim();
        if (compatibility != null && compatibility.length() > SkillMarkdown.MAX_COMPATIBILITY_LENGTH) {
            compatibility = Utils.truncate(compatibility, SkillMarkdown.MAX_COMPATIBILITY_LENGTH);
        }
        String skillName = SkillMarkdown.standardName(row.skillKey);
        SkillMarkdown.ParsedSkill skill = new SkillMarkdown.ParsedSkill(
                skillName, description, license, compatibility, metadata, allowedTools,
                row.promptMd == null ? "" : row.promptMd);
        String markdown = SkillMarkdown.render(skill);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
                zip.putNextEntry(new ZipEntry(skillName + "/" + SkillPackage.SKILL_FILE));
                zip.write(markdown.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            return new SkillExport(skillName + ".zip", bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("导出 SKILL.md 包失败", e);
        }
    }

    private static Map<String, String> parseMetadataJson(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            Object value = Utils.jsonMapper().readValue(json, Object.class);
            if (value instanceof Map<?, ?> map) {
                Map<String, String> out = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    out.put(String.valueOf(entry.getKey()),
                            entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
                }
                return out;
            }
        } catch (Exception ignored) {
            // 损坏的 metadata JSON 按空处理
        }
        return Map.of();
    }

    private static Map<String, Object> snapshot(SkillRow row) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("key", row.skillKey);
        map.put("name", row.name);
        map.put("description", row.description);
        map.put("promptMd", row.promptMd);
        map.put("enabled", Boolean.TRUE.equals(row.enabled));
        map.put("source", row.source);
        map.put("trustLevel", row.trustLevel);
        map.put("license", row.license);
        map.put("compatibility", row.compatibility);
        map.put("allowedTools", row.allowedTools);
        map.put("contentHash", row.contentHash);
        return map;
    }

    private static SkillAdminView toView(SkillRow row) {
        String source = row.source == null || row.source.isBlank() ? SOURCE_LOCAL : row.source;
        String trust = row.trustLevel == null || row.trustLevel.isBlank()
                ? (SOURCE_IMPORT.equals(source) ? TRUST_COMMUNITY : TRUST_LOCAL) : row.trustLevel;
        List<String> allowedTools = row.allowedTools == null || row.allowedTools.isBlank()
                ? List.of() : List.of(row.allowedTools.trim().split("\\s+"));
        return new SkillAdminView(row.id, row.skillKey, row.name,
                row.description == null ? "" : row.description, row.promptMd,
                row.enabled == null || row.enabled, false, row.createdAt,
                source, trust, row.license, row.compatibility, parseMetadataJson(row.metadataJson),
                allowedTools, row.contentHash);
    }
}
