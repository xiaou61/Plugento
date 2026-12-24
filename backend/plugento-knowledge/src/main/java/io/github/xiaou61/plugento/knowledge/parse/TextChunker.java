package io.github.xiaou61.plugento.knowledge.parse;

import java.util.ArrayList;
import java.util.List;

/** 结构化分块：按段落累积到目标长度，超长段滑窗切分并保留少量重叠。 */
public final class TextChunker {

    public record Chunk(String text, String anchor, int tokenCount) {}

    private TextChunker() {}

    public static List<Chunk> chunk(List<DocumentParser.Section> sections, int maxChars, int overlap) {
        int limit = Math.max(120, maxChars);
        int overlapChars = Math.max(0, Math.min(overlap, limit / 3));
        List<Chunk> out = new ArrayList<>();
        for (DocumentParser.Section section : sections) {
            String text = section.text() == null ? "" : section.text().replace("\r\n", "\n").trim();
            if (text.isEmpty()) {
                continue;
            }
            String[] paragraphs = text.split("\n\\s*\n|\n(?=#{1,6}\\s)");
            StringBuilder buffer = new StringBuilder();
            for (String paragraph : paragraphs) {
                String cleaned = paragraph.trim();
                if (cleaned.isEmpty()) {
                    continue;
                }
                if (cleaned.length() > limit) {
                    flush(out, buffer, section.anchor());
                    slide(out, cleaned, section.anchor(), limit, overlapChars);
                    continue;
                }
                if (buffer.length() > 0 && buffer.length() + 2 + cleaned.length() > limit) {
                    flush(out, buffer, section.anchor());
                }
                if (buffer.length() > 0) {
                    buffer.append("\n\n");
                }
                buffer.append(cleaned);
            }
            flush(out, buffer, section.anchor());
        }
        return out;
    }

    private static void flush(List<Chunk> out, StringBuilder buffer, String anchor) {
        if (buffer.length() > 0) {
            String text = buffer.toString().trim();
            if (!text.isEmpty()) {
                out.add(new Chunk(text, anchor, estimateTokens(text)));
            }
            buffer.setLength(0);
        }
    }

    private static void slide(List<Chunk> out, String text, String anchor, int limit, int overlapChars) {
        // 表格增强：超长 Markdown 表格按行切分，每个分块重复表头（前两行），避免表头与数据错位
        String[] lines = text.split("\n");
        if (lines.length >= 3 && lines[0].strip().startsWith("|")
                && lines[1].matches("^\\s*\\|?[\\s:|-]+\\|[\\s|:-]*$")) {
            String header = lines[0] + "\n" + lines[1];
            StringBuilder current = new StringBuilder(header);
            for (int i = 2; i < lines.length; i++) {
                String line = lines[i];
                if (current.length() > header.length() && current.length() + 1 + line.length() > limit) {
                    String piece = current.toString().trim();
                    out.add(new Chunk(piece, anchor, estimateTokens(piece)));
                    current.setLength(0);
                    current.append(header);
                }
                current.append('\n').append(line);
            }
            if (current.length() > header.length()) {
                String piece = current.toString().trim();
                out.add(new Chunk(piece, anchor, estimateTokens(piece)));
            }
            return;
        }
        int step = Math.max(1, limit - overlapChars);
        for (int start = 0; start < text.length(); start += step) {
            int end = Math.min(text.length(), start + limit);
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                out.add(new Chunk(piece, anchor, estimateTokens(piece)));
            }
            if (end >= text.length()) {
                break;
            }
        }
    }

    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int cjk = 0;
        int ascii = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) < 128) {
                ascii++;
            } else {
                cjk++;
            }
        }
        return Math.max(1, cjk + (int) Math.ceil(ascii / 4.0));
    }
}
