package io.github.xiaou61.plugento.kernel.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkillMarkdownTest {

    private static final String VALID = """
            ---
            name: pdf-processing
            description: "Extract text and tables from PDF files: use when the user mentions PDFs."
            license: Apache-2.0
            compatibility: Requires python3 and pdfplumber
            metadata:
              author: example-org
              version: "1.0"
            allowed-tools: Bash(python) Read Write
            ---

            # PDF Processing

            Use pdfplumber to extract text.
            """;

    @Test
    @DisplayName("解析合法 SKILL.md：必填/可选字段、metadata 映射、allowed-tools 与正文")
    void parsesValidSkillMarkdown() {
        SkillMarkdown.ParsedSkill skill = SkillMarkdown.parse(VALID);
        assertThat(skill.name()).isEqualTo("pdf-processing");
        assertThat(skill.description()).startsWith("Extract text and tables");
        assertThat(skill.license()).isEqualTo("Apache-2.0");
        assertThat(skill.compatibility()).isEqualTo("Requires python3 and pdfplumber");
        assertThat(skill.metadata()).containsEntry("author", "example-org").containsEntry("version", "1.0");
        assertThat(skill.allowedTools()).containsExactly("Bash(python)", "Read", "Write");
        assertThat(skill.body()).isEqualTo("# PDF Processing\n\nUse pdfplumber to extract text.");
    }

    @Test
    @DisplayName("支持块标量、行内列表与 CRLF/BOM，未知字段忽略")
    void supportsBlockScalarInlineListAndUnknownFields() {
        String markdown = "\uFEFF---\r\n"
                + "name: data-cleaner\r\n"
                + "description: >-\r\n"
                + "  Clean tables before analysis\r\n"
                + "  and report issues.\r\n"
                + "future-field: anything\r\n"
                + "allowed-tools: [read_table, write_result]\r\n"
                + "---\r\n"
                + "\r\nBody text\r\n";
        SkillMarkdown.ParsedSkill skill = SkillMarkdown.parse(markdown);
        assertThat(skill.name()).isEqualTo("data-cleaner");
        assertThat(skill.description()).isEqualTo("Clean tables before analysis and report issues.");
        assertThat(skill.allowedTools()).containsExactly("read_table", "write_result");
        assertThat(skill.body()).isEqualTo("Body text");
    }

    @Test
    @DisplayName("渲染后可重新解析（元数据、license、allowed-tools 保留）")
    void renderRoundTrips() {
        SkillMarkdown.ParsedSkill original = SkillMarkdown.parse(VALID);
        String rendered = SkillMarkdown.render(original);
        SkillMarkdown.ParsedSkill reparsed = SkillMarkdown.parse(rendered);
        assertThat(reparsed.name()).isEqualTo(original.name());
        assertThat(reparsed.description()).isEqualTo(original.description());
        assertThat(reparsed.license()).isEqualTo(original.license());
        assertThat(reparsed.compatibility()).isEqualTo(original.compatibility());
        assertThat(reparsed.metadata()).isEqualTo(original.metadata());
        assertThat(reparsed.allowedTools()).isEqualTo(original.allowedTools());
        assertThat(reparsed.body()).isEqualTo(original.body());

        Map<String, String> tricky = Map.of("author", "a: b # c");
        String quoted = SkillMarkdown.render(new SkillMarkdown.ParsedSkill(
                "quoted-skill", "desc with: colon", null, null, tricky, java.util.List.of(), "body"));
        SkillMarkdown.ParsedSkill back = SkillMarkdown.parse(quoted);
        assertThat(back.description()).isEqualTo("desc with: colon");
        assertThat(back.metadata()).containsEntry("author", "a: b # c");
    }

    @Test
    @DisplayName("name 校验：小写字母数字连字符、≤64、无首尾/连续连字符")
    void validatesName() {
        assertThat(SkillMarkdown.isValidName("pdf-processing")).isTrue();
        assertThat(SkillMarkdown.isValidName("a1-b2")).isTrue();
        assertThat(SkillMarkdown.isValidName("PDF")).isFalse();
        assertThat(SkillMarkdown.isValidName("-lead")).isFalse();
        assertThat(SkillMarkdown.isValidName("trail-")).isFalse();
        assertThat(SkillMarkdown.isValidName("double--hyphen")).isFalse();
        assertThat(SkillMarkdown.isValidName("under_score")).isFalse();
        assertThat(SkillMarkdown.isValidName("a".repeat(65))).isFalse();
        assertThat(SkillMarkdown.isValidName("a".repeat(64))).isTrue();
        assertThat(SkillMarkdown.standardName("My_Skill--Name!")).isEqualTo("my-skill-name");
        assertThat(SkillMarkdown.standardName("---")).isEqualTo("skill");
    }

    @Test
    @DisplayName("非法 SKILL.md 给出可读错误：frontmatter、必填字段、长度、类型与正文")
    void rejectsInvalidMarkdown() {
        assertThatThrownBy(() -> SkillMarkdown.parse("# no frontmatter"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("frontmatter");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: a\ndescription: b\n"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("结束的 ---");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: Bad\ndescription: ok\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("name 只能由小写字母");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\ndescription: ok\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("缺少必填字段：name");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("缺少必填字段：description");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: " + "x".repeat(1025) + "\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description 长度");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: ok\n---\n   \n"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("正文不能为空");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: ok\nmetadata:\n  nested:\n    bad: x\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("嵌套");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: ok\nmetadata:\n  - a\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("metadata 必须是 string→string 映射");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: ok\nallowed-tools: bad tool!\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("allowed-tools");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\nname: dup\ndescription: ok\n---\nbody"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("字段重复");
        assertThatThrownBy(() -> SkillMarkdown.parse("---\nname: ok\ndescription: ok\n---\n" + "b".repeat(60001)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("正文过长");
    }
}
