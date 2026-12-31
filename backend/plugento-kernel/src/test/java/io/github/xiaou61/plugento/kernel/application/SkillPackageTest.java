package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkillPackageTest {

    private static final String SKILL = """
            ---
            name: review-helper
            description: Review pull requests for common issues
            ---

            Review the diff carefully.
            """;

    @Test
    @DisplayName("目录导入：一级子目录 SKILL.md 与目录同名校验，其余文件列入 ignoredFiles")
    void importsDirectoryFiles() {
        SkillPackage.Extraction extraction = SkillPackage.fromFiles(List.of(
                new SkillPackage.SkillFile("review-helper/SKILL.md", SKILL),
                new SkillPackage.SkillFile("review-helper/scripts/run.py", null),
                new SkillPackage.SkillFile("review-helper/references/guide.md", null)));
        assertThat(extraction.skill().name()).isEqualTo("review-helper");
        assertThat(extraction.rootName()).isEqualTo("review-helper");
        assertThat(extraction.ignoredFiles())
                .containsExactly("review-helper/scripts/run.py", "review-helper/references/guide.md");
    }

    @Test
    @DisplayName("目录导入：缺少/多个 SKILL.md、目录名不一致、多级嵌套、路径穿越都拒绝")
    void rejectsBadDirectoryInputs() {
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(new SkillPackage.SkillFile("a/README.md", "x"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("缺少 SKILL.md");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(
                new SkillPackage.SkillFile("review-helper/SKILL.md", SKILL),
                new SkillPackage.SkillFile("other/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("多个 SKILL.md");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(new SkillPackage.SkillFile("other/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("必须与所在目录名");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(
                new SkillPackage.SkillFile("a/b/review-helper/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("根目录或一级子目录");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(new SkillPackage.SkillFile("../review-helper/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("非法片段");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(new SkillPackage.SkillFile("/etc/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("绝对路径");
        assertThatThrownBy(() -> SkillPackage.fromFiles(List.of(new SkillPackage.SkillFile("review-helper/SKILL.md", null))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("内容为空");
    }

    @Test
    @DisplayName("zip 导入：读取 SKILL.md、忽略其他文件与 macOS 元数据")
    void importsZipPackage() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("review-helper/SKILL.md", SKILL);
        entries.put("review-helper/scripts/run.py", "print('hi')");
        entries.put("__MACOSX/review-helper/._SKILL.md", "junk");
        entries.put("review-helper/.DS_Store", "junk");
        SkillPackage.Extraction extraction = SkillPackage.fromZip(zip(entries));
        assertThat(extraction.skill().name()).isEqualTo("review-helper");
        assertThat(extraction.ignoredFiles()).containsExactly("review-helper/scripts/run.py");

        SkillPackage.Extraction flat = SkillPackage.fromZip(zip(Map.of("SKILL.md", SKILL)));
        assertThat(flat.rootName()).isNull();
        assertThat(flat.skill().name()).isEqualTo("review-helper");
    }

    @Test
    @DisplayName("zip 导入：路径穿越、缺少 SKILL.md、过大与压缩炸弹都拒绝")
    void rejectsUnsafeZip() throws Exception {
        assertThatThrownBy(() -> SkillPackage.fromZip(zip(Map.of("../evil/SKILL.md", SKILL))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("非法片段");
        assertThatThrownBy(() -> SkillPackage.fromZip(zip(Map.of("README.md", "no skill"))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("缺少 SKILL.md");
        String huge = "x".repeat(1_100_000);
        assertThatThrownBy(() -> SkillPackage.fromZip(zip(Map.of("SKILL.md", SKILL, "assets/big.txt", huge))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("解压后过大");
        assertThatThrownBy(() -> SkillPackage.fromZip(new byte[SkillPackage.MAX_ZIP_BYTES + 1]))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("zip 包过大");
        assertThatThrownBy(() -> SkillPackage.fromZip(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不能为空");
    }

    private static byte[] zip(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
