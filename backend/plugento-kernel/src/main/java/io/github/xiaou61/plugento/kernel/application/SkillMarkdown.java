package io.github.xiaou61.plugento.kernel.application;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Agent Skills 开放标准（SKILL.md）frontmatter 解析、校验与渲染（ADR-0102）。
 *
 * <p>只实现标准的 YAML 子集：顶层标量/块标量/嵌套映射/列表与行内列表，未知字段忽略（向前兼容），
 * 不引入额外 YAML 依赖。校验规则：name 小写字母数字与连字符（≤64，无首尾/连续连字符，与父目录同名由
 * {@link SkillPackage} 校验）、description 必填（≤1024）、license（≤128）、compatibility（≤500）、
 * metadata（string→string）、allowed-tools（空格分隔工具名或字符串列表）。</p>
 */
public final class SkillMarkdown {

    public static final int MAX_NAME_LENGTH = 64;
    public static final int MAX_DESCRIPTION_LENGTH = 1024;
    public static final int MAX_LICENSE_LENGTH = 128;
    public static final int MAX_COMPATIBILITY_LENGTH = 500;
    public static final int MAX_ALLOWED_TOOLS_LENGTH = 1024;
    public static final int MAX_METADATA_ENTRIES = 32;
    public static final int MAX_BODY_BYTES = 60000;

    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z0-9]+(?:-[a-z0-9]+)*$");
    private static final Pattern KEY_PATTERN = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final Pattern TOOL_TOKEN_PATTERN = Pattern.compile("^[A-Za-z0-9_.:/*()@-]+$");

    private SkillMarkdown() {}

    /** 校验后的 SKILL.md 内容（正文为去除首尾空白的 Markdown）。 */
    public record ParsedSkill(
            String name,
            String description,
            String license,
            String compatibility,
            Map<String, String> metadata,
            List<String> allowedTools,
            String body) {

        public ParsedSkill {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
            allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        }
    }

    /** 是否为合法的 Agent Skills name。 */
    public static boolean isValidName(String name) {
        return name != null && name.length() <= MAX_NAME_LENGTH && NAME_PATTERN.matcher(name).matches();
    }

    /** 把任意技能 key 规范化为标准 name（小写字母数字与连字符，≤64），用于导出旧数据。 */
    public static String standardName(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+", "")
                .replaceAll("-+$", "");
        if (value.length() > MAX_NAME_LENGTH) {
            value = value.substring(0, MAX_NAME_LENGTH).replaceAll("-+$", "");
        }
        return value.isEmpty() ? "skill" : value;
    }

    /** 解析并校验 SKILL.md 文本；不合法抛出 IllegalArgumentException（中文可读消息）。 */
    public static ParsedSkill parse(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            throw new IllegalArgumentException("SKILL.md 内容不能为空");
        }
        String text = markdown.startsWith("\uFEFF") ? markdown.substring(1) : markdown;
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = text.split("\n", -1);
        if (lines.length == 0 || !"---".equals(lines[0].trim())) {
            throw new IllegalArgumentException("SKILL.md 必须以 --- 包裹的 YAML frontmatter 开头（包含 name 与 description）");
        }
        int close = -1;
        for (int i = 1; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if ("---".equals(trimmed) || "...".equals(trimmed)) {
                close = i;
                break;
            }
        }
        if (close < 0) {
            throw new IllegalArgumentException("SKILL.md 的 frontmatter 缺少结束的 ---");
        }
        String yaml = String.join("\n", java.util.Arrays.copyOfRange(lines, 1, close));
        String body = String.join("\n", java.util.Arrays.copyOfRange(lines, close + 1, lines.length)).trim();
        Map<String, Object> front = parseYamlSubset(yaml);

        String name = requireText(front.get("name"), "name").trim();
        if (name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("name 长度不能超过 " + MAX_NAME_LENGTH + " 字符");
        }
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("name 只能由小写字母、数字和连字符组成，且不能以连字符开头/结尾或包含连续连字符");
        }
        String description = requireText(front.get("description"), "description").trim();
        if (description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new IllegalArgumentException("description 长度不能超过 " + MAX_DESCRIPTION_LENGTH + " 字符");
        }
        String license = optionalText(front.get("license"), "license", MAX_LICENSE_LENGTH);
        String compatibility = optionalText(front.get("compatibility"), "compatibility", MAX_COMPATIBILITY_LENGTH);
        Map<String, String> metadata = parseMetadata(front.get("metadata"));
        List<String> allowedTools = parseAllowedTools(front.get("allowed-tools"));

        if (body.isEmpty()) {
            throw new IllegalArgumentException("SKILL.md 正文不能为空（frontmatter 之后需要技能说明正文）");
        }
        if (body.getBytes(StandardCharsets.UTF_8).length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("SKILL.md 正文过长（UTF-8 不超过 " + MAX_BODY_BYTES + " 字节）");
        }
        return new ParsedSkill(name, description, license, compatibility, metadata, allowedTools, body);
    }

    /** 渲染为标准 SKILL.md（frontmatter + 正文），用于导出。 */
    public static String render(ParsedSkill skill) {
        StringBuilder out = new StringBuilder();
        out.append("---\n");
        out.append("name: ").append(yamlScalar(skill.name())).append('\n');
        out.append("description: ").append(yamlScalar(skill.description())).append('\n');
        if (skill.license() != null) {
            out.append("license: ").append(yamlScalar(skill.license())).append('\n');
        }
        if (skill.compatibility() != null) {
            out.append("compatibility: ").append(yamlScalar(skill.compatibility())).append('\n');
        }
        if (skill.metadata() != null && !skill.metadata().isEmpty()) {
            out.append("metadata:\n");
            for (Map.Entry<String, String> entry : skill.metadata().entrySet()) {
                out.append("  ").append(entry.getKey()).append(": ").append(yamlScalar(entry.getValue())).append('\n');
            }
        }
        if (skill.allowedTools() != null && !skill.allowedTools().isEmpty()) {
            out.append("allowed-tools: ").append(String.join(" ", skill.allowedTools())).append('\n');
        }
        out.append("---\n\n");
        out.append(skill.body() == null ? "" : skill.body());
        out.append('\n');
        return out.toString();
    }

    // ---------- 字段校验 ----------

    private static String requireText(Object value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("frontmatter 缺少必填字段：" + field);
        }
        if (value instanceof List<?> || value instanceof Map<?, ?>) {
            throw new IllegalArgumentException("frontmatter 字段 " + field + " 必须是字符串");
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("frontmatter 字段 " + field + " 不能为空");
        }
        return text;
    }

    private static String optionalText(Object value, String field, int maxLength) {
        if (value == null) {
            return null;
        }
        if (value instanceof List<?> || value instanceof Map<?, ?>) {
            throw new IllegalArgumentException("frontmatter 字段 " + field + " 必须是字符串");
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(field + " 长度不能超过 " + maxLength + " 字符");
        }
        return text;
    }

    private static Map<String, String> parseMetadata(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("metadata 必须是 string→string 映射");
        }
        if (map.size() > MAX_METADATA_ENTRIES) {
            throw new IllegalArgumentException("metadata 最多 " + MAX_METADATA_ENTRIES + " 项");
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey()).trim();
            if (!KEY_PATTERN.matcher(key).matches() || key.length() > 64) {
                throw new IllegalArgumentException("metadata 的键不合法：" + key);
            }
            Object raw = entry.getValue();
            if (raw instanceof Map<?, ?> || raw instanceof List<?>) {
                throw new IllegalArgumentException("metadata." + key + " 必须是字符串");
            }
            String text = raw == null ? "" : String.valueOf(raw).trim();
            if (text.length() > 500) {
                throw new IllegalArgumentException("metadata." + key + " 长度不能超过 500 字符");
            }
            out.put(key, text);
        }
        return out;
    }

    private static List<String> parseAllowedTools(Object value) {
        if (value == null) {
            return List.of();
        }
        List<String> raw = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?>) {
                    throw new IllegalArgumentException("allowed-tools 列表项必须是字符串");
                }
                raw.add(String.valueOf(item));
            }
        } else if (value instanceof Map<?, ?>) {
            throw new IllegalArgumentException("allowed-tools 需为空格分隔的工具名或字符串列表");
        } else {
            String text = String.valueOf(value).trim();
            if (text.isEmpty()) {
                return List.of();
            }
            raw.addAll(List.of(text.split("\\s+")));
        }
        List<String> out = new ArrayList<>();
        for (String item : raw) {
            String token = item == null ? "" : item.trim();
            if (token.isEmpty()) {
                continue;
            }
            if (token.length() > 100 || !TOOL_TOKEN_PATTERN.matcher(token).matches()) {
                throw new IllegalArgumentException("allowed-tools 包含不合法的工具名：" + token);
            }
            if (out.size() >= 50) {
                throw new IllegalArgumentException("allowed-tools 最多 50 个工具");
            }
            out.add(token);
        }
        if (String.join(" ", out).length() > MAX_ALLOWED_TOOLS_LENGTH) {
            throw new IllegalArgumentException("allowed-tools 总长度不能超过 " + MAX_ALLOWED_TOOLS_LENGTH + " 字符");
        }
        return out;
    }

    // ---------- YAML 子集解析 ----------

    private record Line(int indent, String text, int number) {}

    private static Map<String, Object> parseYamlSubset(String yaml) {
        List<Line> raw = new ArrayList<>();
        String[] lines = yaml.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String stripped = line.strip();
            if (stripped.isEmpty() || stripped.startsWith("#")) {
                continue;
            }
            int indent = 0;
            while (indent < line.length() && line.charAt(indent) == ' ') {
                indent++;
            }
            if (line.charAt(indent) == '\t') {
                throw new IllegalArgumentException("frontmatter 第 " + (i + 1) + " 行不能使用 Tab 缩进");
            }
            raw.add(new Line(indent, line, i + 1));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        int[] idx = {0};
        parseMapping(raw, idx, 0, out, true);
        if (idx[0] < raw.size()) {
            throw new IllegalArgumentException("frontmatter 第 " + raw.get(idx[0]).number() + " 行缩进不合法");
        }
        return out;
    }

    /** 解析同缩进层级的 key: value；nested=true 时可继续解析下一层缩进。 */
    private static void parseMapping(List<Line> lines, int[] idx, int indent, Map<String, Object> target,
            boolean topLevel) {
        while (idx[0] < lines.size()) {
            Line line = lines.get(idx[0]);
            if (line.indent() < indent) {
                return;
            }
            if (line.indent() > indent) {
                throw new IllegalArgumentException("frontmatter 第 " + line.number() + " 行缩进不合法");
            }
            String content = line.text().substring(indent);
            int colon = findSeparatorColon(content);
            if (colon <= 0) {
                throw new IllegalArgumentException("frontmatter 第 " + line.number() + " 行缺少 key: value 结构");
            }
            String key = content.substring(0, colon).trim();
            if (!KEY_PATTERN.matcher(key).matches()) {
                throw new IllegalArgumentException("frontmatter 第 " + line.number() + " 行的键不合法：" + key);
            }
            if (target.containsKey(key)) {
                throw new IllegalArgumentException("frontmatter 字段重复：" + key);
            }
            String rest = content.substring(colon + 1).trim();
            idx[0]++;
            if (!rest.isEmpty()) {
                if (isBlockScalarHeader(rest)) {
                    target.put(key, parseBlockScalar(lines, idx, indent, rest));
                } else if (rest.startsWith("[") && rest.endsWith("]")) {
                    target.put(key, parseInlineList(rest, line.number()));
                } else {
                    target.put(key, parseScalar(rest, line.number()));
                }
                continue;
            }
            // key: 后换行 → 嵌套映射或列表（只允许一层）
            if (idx[0] < lines.size() && lines.get(idx[0]).indent() > indent) {
                if (!topLevel) {
                    throw new IllegalArgumentException("frontmatter 第 " + line.number() + " 行不支持超过两层的嵌套结构");
                }
                int childIndent = lines.get(idx[0]).indent();
                if (lines.get(idx[0]).text().strip().startsWith("- ")) {
                    target.put(key, parseBlockList(lines, idx, childIndent));
                } else {
                    Map<String, Object> child = new LinkedHashMap<>();
                    parseMapping(lines, idx, childIndent, child, false);
                    target.put(key, child);
                }
            } else {
                target.put(key, null);
            }
        }
    }

    private static List<String> parseBlockList(List<Line> lines, int[] idx, int indent) {
        List<String> out = new ArrayList<>();
        while (idx[0] < lines.size()) {
            Line line = lines.get(idx[0]);
            if (line.indent() < indent) {
                break;
            }
            if (line.indent() != indent) {
                throw new IllegalArgumentException("frontmatter 第 " + line.number() + " 行缩进不合法");
            }
            String content = line.text().substring(indent);
            if (!content.startsWith("- ")) {
                break;
            }
            out.add(String.valueOf(parseScalar(content.substring(2).trim(), line.number())));
            idx[0]++;
        }
        return out;
    }

    private static String parseBlockScalar(List<Line> lines, int[] idx, int indent, String header) {
        boolean folded = header.startsWith(">");
        boolean strip = header.contains("-");
        boolean keep = header.contains("+");
        List<String> content = new ArrayList<>();
        int blockIndent = -1;
        while (idx[0] < lines.size()) {
            Line line = lines.get(idx[0]);
            if (line.indent() <= indent) {
                break;
            }
            if (blockIndent < 0) {
                blockIndent = line.indent();
            }
            String raw = line.text();
            content.add(raw.length() >= blockIndent ? raw.substring(blockIndent) : "");
            idx[0]++;
        }
        String joined;
        if (folded) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < content.size(); i++) {
                String item = content.get(i);
                if (i > 0) {
                    boolean blankGap = item.isEmpty() || content.get(i - 1).isEmpty();
                    sb.append(blankGap ? "\n" : " ");
                }
                sb.append(item);
            }
            joined = sb.toString();
        } else {
            joined = String.join("\n", content);
        }
        if (strip) {
            return joined.stripTrailing();
        }
        if (keep) {
            return joined + "\n";
        }
        return joined.isEmpty() ? "" : joined.stripTrailing();
    }

    private static List<String> parseInlineList(String raw, int lineNumber) {
        String inner = raw.substring(1, raw.length() - 1).trim();
        List<String> out = new ArrayList<>();
        if (inner.isEmpty()) {
            return out;
        }
        StringBuilder current = new StringBuilder();
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
                current.append(c);
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
                current.append(c);
            } else if (c == ',' && !inSingle && !inDouble) {
                out.add(String.valueOf(parseScalar(current.toString().trim(), lineNumber)));
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (inSingle || inDouble) {
            throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行列表引号未闭合");
        }
        out.add(String.valueOf(parseScalar(current.toString().trim(), lineNumber)));
        return out;
    }

    private static int findSeparatorColon(String content) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == ':' && !inSingle && !inDouble) {
                if (i + 1 >= content.length() || Character.isWhitespace(content.charAt(i + 1))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String parseScalar(String raw, int lineNumber) {
        String value = raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        if (value.startsWith("'")) {
            if (value.length() < 2 || !value.endsWith("'")) {
                throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行单引号未闭合");
            }
            return value.substring(1, value.length() - 1).replace("''", "'");
        }
        if (value.startsWith("\"")) {
            if (value.length() < 2 || !value.endsWith("\"")) {
                throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行双引号未闭合");
            }
            return unescapeDoubleQuoted(value.substring(1, value.length() - 1), lineNumber);
        }
        // 去掉行尾注释（空白 + # 开头）
        int comment = -1;
        for (int i = 1; i < value.length(); i++) {
            if (value.charAt(i) == '#' && Character.isWhitespace(value.charAt(i - 1))) {
                comment = i;
                break;
            }
        }
        if (comment > 0) {
            value = value.substring(0, comment).trim();
        }
        return value;
    }

    private static String unescapeDoubleQuoted(String raw, int lineNumber) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (i + 1 >= raw.length()) {
                throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行转义不合法");
            }
            char next = raw.charAt(++i);
            switch (next) {
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> sb.append('\r');
                case '"' -> sb.append('"');
                case '\\' -> sb.append('\\');
                case '/' -> sb.append('/');
                case 'u' -> {
                    if (i + 4 >= raw.length()) {
                        throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行 unicode 转义不合法");
                    }
                    try {
                        sb.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("frontmatter 第 " + lineNumber + " 行 unicode 转义不合法");
                    }
                    i += 4;
                }
                default -> sb.append(next);
            }
        }
        return sb.toString();
    }

    private static boolean isBlockScalarHeader(String rest) {
        String head = rest;
        int comment = head.indexOf(" #");
        if (comment > 0) {
            head = head.substring(0, comment).trim();
        }
        return head.matches("^[|>][+-]?$");
    }

    /** YAML 标量输出：必要时双引号包裹并转义。 */
    static String yamlScalar(String value) {
        if (value == null) {
            return "''";
        }
        boolean needsQuote = value.isEmpty()
                || value.startsWith(" ") || value.endsWith(" ")
                || value.startsWith("-") || value.startsWith("?") || value.startsWith(":")
                || value.startsWith("#") || value.startsWith("&") || value.startsWith("*")
                || value.startsWith("!") || value.startsWith("|") || value.startsWith(">")
                || value.startsWith("'") || value.startsWith("\"") || value.startsWith("[")
                || value.startsWith("]") || value.startsWith("{") || value.startsWith("}")
                || value.startsWith("@") || value.startsWith("`") || value.startsWith("%")
                || value.contains(": ") || value.contains(" #") || value.endsWith(":")
                || value.contains("\n") || value.contains("\t") || value.contains("\"");
        if (!needsQuote) {
            return value;
        }
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
