package io.github.xiaou61.plugento.kernel.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Agent Skills 技能包（SKILL.md 单文件 / 目录多文件 / zip）解析（ADR-0102）。
 *
 * <p>首版仅支持纯文本技能：只读取 SKILL.md（位于包根或一级子目录，且子目录名须与 frontmatter name 一致），
 * 其余文件（scripts/references/assets 等）不保存，仅列入 ignoredFiles 提示管理员。</p>
 */
public final class SkillPackage {

    public static final int MAX_ZIP_BYTES = 1_000_000;
    public static final int MAX_ENTRIES = 200;
    public static final int MAX_UNCOMPRESSED_BYTES = 1_000_000;
    public static final int MAX_SKILL_MD_BYTES = 65536;
    public static final String SKILL_FILE = "SKILL.md";

    private SkillPackage() {}

    /** 目录导入的单文件（content 可空=不读取正文，仅取路径）。 */
    public record SkillFile(String path, String content) {}

    public record Extraction(SkillMarkdown.ParsedSkill skill, String rootName, List<String> ignoredFiles) {}

    public static Extraction fromMarkdown(String markdown) {
        SkillMarkdown.ParsedSkill skill = SkillMarkdown.parse(markdown);
        return new Extraction(skill, null, List.of());
    }

    /** 目录/多文件导入：必须恰好包含一个 SKILL.md（根或一级子目录）。 */
    public static Extraction fromFiles(List<SkillFile> files) {
        if (files == null || files.isEmpty()) {
            throw new IllegalArgumentException("导入文件不能为空");
        }
        if (files.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("文件数量过多（最多 " + MAX_ENTRIES + " 个）");
        }
        String skillPath = null;
        String skillContent = null;
        List<String> ignored = new ArrayList<>();
        for (SkillFile file : files) {
            String path = normalizePath(file == null ? null : file.path());
            if (path.startsWith("__MACOSX/") || path.endsWith(".DS_Store")) {
                continue;
            }
            if (SKILL_FILE.equals(fileName(path))) {
                if (skillPath != null) {
                    throw new IllegalArgumentException("包中包含多个 " + SKILL_FILE + "，无法确定导入哪一个");
                }
                skillPath = path;
                skillContent = file.content();
            } else {
                ignored.add(path);
            }
        }
        if (skillPath == null) {
            throw new IllegalArgumentException("包中缺少 " + SKILL_FILE);
        }
        if (skillContent == null || skillContent.isBlank()) {
            throw new IllegalArgumentException(SKILL_FILE + " 内容为空");
        }
        if (skillContent.getBytes(StandardCharsets.UTF_8).length > MAX_SKILL_MD_BYTES) {
            throw new IllegalArgumentException(SKILL_FILE + " 过大（不超过 " + MAX_SKILL_MD_BYTES + " 字节）");
        }
        return build(skillContent, skillPath, ignored);
    }

    /** zip 包导入：防路径穿越、限制条目数与解压总大小，只读取 SKILL.md。 */
    public static Extraction fromZip(byte[] zipBytes) {
        if (zipBytes == null || zipBytes.length == 0) {
            throw new IllegalArgumentException("zip 包不能为空");
        }
        if (zipBytes.length > MAX_ZIP_BYTES) {
            throw new IllegalArgumentException("zip 包过大（不超过 " + MAX_ZIP_BYTES + " 字节）");
        }
        String skillPath = null;
        String skillContent = null;
        List<String> ignored = new ArrayList<>();
        int entries = 0;
        long totalUncompressed = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ENTRIES) {
                    throw new IllegalArgumentException("zip 包条目过多（最多 " + MAX_ENTRIES + " 个）");
                }
                String path = normalizePath(entry.getName());
                if (entry.isDirectory() || path.endsWith("/")) {
                    continue;
                }
                if (path.startsWith("__MACOSX/") || fileName(path).equals(".DS_Store")) {
                    continue;
                }
                boolean isSkill = SKILL_FILE.equals(fileName(path));
                if (isSkill && skillPath != null) {
                    throw new IllegalArgumentException("zip 包中包含多个 " + SKILL_FILE + "，无法确定导入哪一个");
                }
                java.io.ByteArrayOutputStream content = isSkill ? new java.io.ByteArrayOutputStream() : null;
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    totalUncompressed += read;
                    if (totalUncompressed > MAX_UNCOMPRESSED_BYTES) {
                        throw new IllegalArgumentException("zip 包解压后过大（不超过 " + MAX_UNCOMPRESSED_BYTES + " 字节）");
                    }
                    if (isSkill) {
                        if (content.size() + read > MAX_SKILL_MD_BYTES) {
                            throw new IllegalArgumentException(SKILL_FILE + " 过大（不超过 " + MAX_SKILL_MD_BYTES + " 字节）");
                        }
                        content.write(buffer, 0, read);
                    }
                }
                if (isSkill) {
                    skillPath = path;
                    skillContent = content.toString(StandardCharsets.UTF_8);
                } else {
                    ignored.add(path);
                }
            }
        } catch (IOException | IllegalArgumentException e) {
            if (e instanceof IllegalArgumentException iae) {
                throw iae;
            }
            throw new IllegalArgumentException("zip 包无法解析：" + e.getMessage());
        }
        if (skillPath == null) {
            throw new IllegalArgumentException("zip 包中缺少 " + SKILL_FILE);
        }
        if (skillContent == null || skillContent.isBlank()) {
            throw new IllegalArgumentException(SKILL_FILE + " 内容为空");
        }
        return build(skillContent, skillPath, ignored);
    }

    private static Extraction build(String skillContent, String skillPath, List<String> ignored) {
        String[] segments = skillPath.split("/");
        if (segments.length > 2) {
            throw new IllegalArgumentException(SKILL_FILE + " 必须位于包的根目录或一级子目录");
        }
        String rootName = segments.length == 2 ? segments[0] : null;
        SkillMarkdown.ParsedSkill skill = SkillMarkdown.parse(skillContent);
        if (rootName != null && !rootName.equals(skill.name())) {
            throw new IllegalArgumentException(
                    SKILL_FILE + " 的 name（" + skill.name() + "）必须与所在目录名（" + rootName + "）一致");
        }
        return new Extraction(skill, rootName, List.copyOf(ignored));
    }

    private static String normalizePath(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        String path = raw.replace('\\', '/').trim();
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("文件路径不能是绝对路径：" + raw);
        }
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.isEmpty() || path.contains("\u0000")) {
            throw new IllegalArgumentException("文件路径不合法：" + raw);
        }
        for (String segment : path.split("/")) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("文件路径包含非法片段：" + raw);
            }
        }
        return path;
    }

    private static String fileName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
