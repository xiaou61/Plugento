package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.xiaou61.plugento.common.util.AuditChanges;
import io.github.xiaou61.plugento.common.util.Utils;
import io.github.xiaou61.plugento.kernel.api.admin.SkillAdminApi;
import io.github.xiaou61.plugento.kernel.api.chat.NotFoundException;
import io.github.xiaou61.plugento.kernel.extension.ExtensionManager;
import io.github.xiaou61.plugento.kernel.persistence.SkillMapper;
import io.github.xiaou61.plugento.kernel.persistence.SkillRow;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkillAdminServiceTest {

    private static final String SKILL_MD = """
            ---
            name: review-helper
            description: Review pull requests for common issues
            license: MIT
            compatibility: Pure text
            metadata:
              author: example
            allowed-tools: Read Grep
            ---

            Review the diff carefully and list risky changes.
            """;

    private SkillMapper mapper;
    private ExtensionManager extensionManager;
    private SkillAdminService service;
    private final Map<Long, SkillRow> store = new java.util.concurrent.ConcurrentHashMap<>();
    private long nextId = 1;

    @BeforeEach
    void setUp() {
        mapper = mock(SkillMapper.class);
        extensionManager = mock(ExtensionManager.class);
        when(extensionManager.skills()).thenReturn(List.of());
        when(extensionManager.findSkill(anyString())).thenReturn(Optional.empty());
        when(mapper.findByKey(anyLong(), anyString())).thenAnswer(invocation ->
                store.values().stream()
                        .filter(row -> row.workspaceId == invocation.getArgument(0)
                                && row.skillKey.equals(invocation.getArgument(1)))
                        .findFirst());
        when(mapper.findById(anyLong(), anyLong())).thenAnswer(invocation -> {
            SkillRow row = store.get(invocation.getArgument(0));
            return row != null && row.workspaceId == invocation.getArgument(1) ? Optional.of(row) : Optional.empty();
        });
        doAnswer(invocation -> {
            SkillRow row = invocation.getArgument(0);
            row.id = nextId++;
            if (row.source == null) {
                row.source = "local";
            }
            if (row.trustLevel == null) {
                row.trustLevel = "local";
            }
            store.put(row.id, row);
            return 1;
        }).when(mapper).insert(any(SkillRow.class));
        when(mapper.update(any(SkillRow.class))).thenAnswer(invocation -> {
            SkillRow row = invocation.getArgument(0);
            store.put(row.id, row);
            return 1;
        });
        when(mapper.delete(anyLong(), anyLong())).thenAnswer(invocation -> store.remove(invocation.getArgument(0)) != null ? 1 : 0);
        service = new SkillAdminService(mapper, extensionManager);
    }

    @AfterEach
    void tearDown() {
        AuditChanges.drain();
    }

    @Test
    @DisplayName("导入单文件 SKILL.md：落库 source=import、trustLevel=community，保存 frontmatter 元数据与指纹")
    void importsSkillFromContent() {
        SkillAdminApi.SkillImportResult result = service.importSkill(1L,
                new SkillAdminApi.SkillImportInput("SKILL.md", SKILL_MD, null, null));
        SkillAdminApi.SkillAdminView view = result.skill();
        assertThat(view.id()).isEqualTo(1L);
        assertThat(view.key()).isEqualTo("review-helper");
        assertThat(view.source()).isEqualTo("import");
        assertThat(view.trustLevel()).isEqualTo("community");
        assertThat(view.builtin()).isFalse();
        assertThat(view.license()).isEqualTo("MIT");
        assertThat(view.compatibility()).isEqualTo("Pure text");
        assertThat(view.metadata()).containsEntry("author", "example");
        assertThat(view.allowedTools()).containsExactly("Read", "Grep");
        assertThat(view.promptMd()).isEqualTo("Review the diff carefully and list risky changes.");
        assertThat(view.contentHash()).isEqualTo(Utils.sha256Hex(view.promptMd()));
        assertThat(result.ignoredFiles()).isEmpty();
        assertThat(result.warnings()).anyMatch(warning -> warning.contains("allowed-tools"));
    }

    @Test
    @DisplayName("导入 zip 包（Base64）：忽略脚本文件，目录名不符/重复/来源冲突报错")
    void importsSkillFromZipAndRejectsConflicts() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("review-helper/SKILL.md"));
            zip.write(SKILL_MD.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("review-helper/scripts/run.py"));
            zip.write("print(1)".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String base64 = Base64.getEncoder().encodeToString(bytes.toByteArray());
        SkillAdminApi.SkillImportResult result = service.importSkill(1L,
                new SkillAdminApi.SkillImportInput(null, null, null, base64));
        assertThat(result.skill().key()).isEqualTo("review-helper");
        assertThat(result.ignoredFiles()).containsExactly("review-helper/scripts/run.py");

        assertThatThrownBy(() -> service.importSkill(1L,
                new SkillAdminApi.SkillImportInput(null, SKILL_MD, null, null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("技能已存在：review-helper");
        assertThatThrownBy(() -> service.importSkill(1L,
                new SkillAdminApi.SkillImportInput(null, null, List.of(
                        new SkillAdminApi.SkillFileInput("other/SKILL.md", SKILL_MD)), null)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("必须与所在目录名");
        assertThatThrownBy(() -> service.importSkill(1L,
                new SkillAdminApi.SkillImportInput(null, null, null, "###not-base64###")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Base64");
        assertThatThrownBy(() -> service.importSkill(1L, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("导出 zip 包：<name>.zip 内含 <name>/SKILL.md，可被 SkillMarkdown 重新解析")
    void exportsStandardSkillPackage() throws Exception {
        SkillAdminApi.SkillImportResult imported = service.importSkill(1L,
                new SkillAdminApi.SkillImportInput("SKILL.md", SKILL_MD, null, null));
        SkillAdminApi.SkillExport exported = service.exportSkillPackage(1L, imported.skill().id());
        assertThat(exported.fileName()).isEqualTo("review-helper.zip");
        String markdown = null;
        String entryName = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(exported.content()), StandardCharsets.UTF_8)) {
            ZipEntry entry = zip.getNextEntry();
            entryName = entry.getName();
            markdown = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertThat(entryName).isEqualTo("review-helper/SKILL.md");
        SkillMarkdown.ParsedSkill parsed = SkillMarkdown.parse(markdown);
        assertThat(parsed.name()).isEqualTo("review-helper");
        assertThat(parsed.description()).isEqualTo("Review pull requests for common issues");
        assertThat(parsed.license()).isEqualTo("MIT");
        assertThat(parsed.compatibility()).isEqualTo("Pure text");
        assertThat(parsed.metadata()).containsEntry("author", "example");
        assertThat(parsed.allowedTools()).containsExactly("Read", "Grep");
        assertThat(parsed.body()).isEqualTo("Review the diff carefully and list risky changes.");

        assertThatThrownBy(() -> service.exportSkillPackage(2L, imported.skill().id()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("本地新增与模板安装记录来源/信任等级，插件技能视图标 official")
    void tagsSourceAndTrustLevel() {
        SkillAdminApi.SkillAdminView created = service.create(1L,
                new SkillAdminApi.SkillAdminInput("local-skill", "本地技能", "desc", "prompt body", true));
        assertThat(created.source()).isEqualTo("local");
        assertThat(created.trustLevel()).isEqualTo("local");
        assertThat(created.contentHash()).isEqualTo(Utils.sha256Hex("prompt body"));

        SkillAdminApi.SkillAdminView template = service.installTemplate(1L, "meeting-minutes");
        assertThat(template.source()).isEqualTo("template");
        assertThat(template.trustLevel()).isEqualTo("local");

        when(extensionManager.skills()).thenReturn(List.of(
                new ExtensionManager.PluginSkill("excel", "excel-reconcile", "两表对账", "desc", "prompt", List.of())));
        SkillAdminApi.SkillAdminView pluginView = service.list(1L,
                new io.github.xiaou61.plugento.kernel.api.common.PageQuery(1, 10)).items().stream()
                .filter(item -> item.key().equals("excel-reconcile")).findFirst().orElseThrow();
        assertThat(pluginView.builtin()).isTrue();
        assertThat(pluginView.source()).isEqualTo("plugin");
        assertThat(pluginView.trustLevel()).isEqualTo("official");
    }
}
