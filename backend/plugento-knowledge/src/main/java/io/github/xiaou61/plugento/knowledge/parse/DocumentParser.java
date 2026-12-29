package io.github.xiaou61.plugento.knowledge.parse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** 知识文档解析：按格式抽取带锚点与标题路径的文本片段，并限制页数/行数/总字符数。 */
public final class DocumentParser {

    private static final int MAX_PDF_PAGES = 500;
    private static final int MAX_XLSX_ROWS_PER_SHEET = 20000;
    private static final int MAX_XLSX_COLS = 200;
    private static final int MAX_DOCX_BLOCKS = 5000;
    private static final int MAX_PPTX_SLIDES = 500;
    private static final int MAX_TOTAL_CHARS = 5_000_000;

    public record Section(String anchor, String headingPath, String text) {
        public Section(String anchor, String text) {
            this(anchor, anchor, text);
        }
    }

    private DocumentParser() {}

    public static List<Section> parse(Path file, String fileName) throws IOException {
        String name = fileName == null ? file.getFileName().toString() : fileName;
        String ext = extension(name);
        List<Section> sections = switch (ext) {
            case "md", "markdown" -> parseMarkdown(Files.readString(file, StandardCharsets.UTF_8));
            case "txt", "log" -> List.of(new Section("正文", "正文", Files.readString(file, StandardCharsets.UTF_8)));
            case "csv" -> List.of(new Section("CSV", "CSV", Files.readString(file, StandardCharsets.UTF_8)));
            case "json" -> List.of(new Section("JSON", "JSON", Files.readString(file, StandardCharsets.UTF_8)));
            case "html", "htm" -> parseHtml(Files.readString(file, StandardCharsets.UTF_8));
            case "pdf" -> parsePdf(file);
            case "docx" -> parseDocx(file);
            case "xlsx" -> parseXlsx(file);
            case "pptx" -> parsePptx(file);
            default -> throw new IllegalArgumentException(
                    "不支持的文档类型：" + ext + "（支持 md/txt/csv/json/html/pdf/docx/xlsx/pptx）");
        };
        enforceTotalChars(sections);
        return sections;
    }

    private static void enforceTotalChars(List<Section> sections) {
        long total = 0;
        for (Section section : sections) {
            total += section.text() == null ? 0 : section.text().length();
            if (total > MAX_TOTAL_CHARS) {
                throw new IllegalArgumentException("文档解析文本超过上限（最多 " + MAX_TOTAL_CHARS + " 字符）");
            }
        }
    }

    private static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static List<Section> parseMarkdown(String text) {
        List<Section> sections = new ArrayList<>();
        String[] levels = new String[6];
        String anchor = "正文";
        String path = "正文";
        StringBuilder buf = new StringBuilder();
        for (String line : text.split("\\R", -1)) {
            if (line.matches("^#{1,6}\\s+.*")) {
                if (!buf.isEmpty()) {
                    sections.add(new Section(anchor, path, buf.toString()));
                    buf.setLength(0);
                }
                int level = 0;
                while (level < 6 && line.charAt(level) == '#') {
                    level++;
                }
                levels[Math.max(0, level - 1)] = line.replaceFirst("^#{1,6}\\s+", "").trim();
                for (int i = level; i < 6; i++) {
                    levels[i] = null;
                }
                anchor = levels[level - 1] == null ? "正文" : levels[level - 1];
                path = joinHeadingPath(levels);
            } else {
                buf.append(line).append('\n');
            }
        }
        if (!buf.isEmpty()) {
            sections.add(new Section(anchor, path, buf.toString()));
        }
        return sections;
    }

    private static String joinHeadingPath(String[] levels) {
        List<String> parts = new ArrayList<>();
        for (String level : levels) {
            if (level != null && !level.isBlank()) {
                parts.add(level.trim());
            }
        }
        return parts.isEmpty() ? "正文" : String.join(" > ", parts);
    }

    private static List<Section> parseHtml(String html) {
        org.jsoup.nodes.Document doc = Jsoup.parse(html);
        Element body = doc.body();
        List<Section> sections = new ArrayList<>();
        String[] levels = new String[6];
        String anchor = "正文";
        String path = "正文";
        StringBuilder buf = new StringBuilder();
        for (Element el : body.getAllElements()) {
            if (el == body) {
                continue;
            }
            String tag = el.normalName();
            if (tag.matches("h[1-6]")) {
                if (!buf.toString().isBlank()) {
                    sections.add(new Section(anchor, path, buf.toString()));
                    buf.setLength(0);
                }
                int level = tag.charAt(1) - '0';
                String title = el.text().trim();
                if (title.isEmpty()) {
                    continue;
                }
                levels[level - 1] = title;
                for (int i = level; i < 6; i++) {
                    levels[i] = null;
                }
                anchor = title;
                path = joinHeadingPath(levels);
            } else if (tag.matches("p|li|td|th|pre|blockquote|dd|dt")) {
                String own = el.ownText().trim();
                if (!own.isEmpty()) {
                    buf.append(own).append('\n');
                }
            }
        }
        if (!buf.toString().isBlank()) {
            sections.add(new Section(anchor, path, buf.toString()));
        }
        if (sections.isEmpty()) {
            String text = body.text();
            if (!text.isBlank()) {
                sections.add(new Section("正文", "正文", text));
            }
        }
        return sections;
    }

    private static List<Section> parsePdf(Path file) throws IOException {
        List<Section> sections = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            int pages = document.getNumberOfPages();
            if (pages > MAX_PDF_PAGES) {
                throw new IllegalArgumentException("PDF 页数超过上限（最多 " + MAX_PDF_PAGES + " 页）");
            }
            for (int page = 1; page <= pages; page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String text = stripper.getText(document);
                if (text != null && !text.isBlank()) {
                    String anchor = "第 " + page + " 页";
                    sections.add(new Section(anchor, anchor, text));
                }
            }
        }
        return sections;
    }

    private static List<Section> parseDocx(Path file) throws IOException {
        List<Section> sections = new ArrayList<>();
        String[] levels = new String[6];
        String anchor = "文档正文";
        String path = "文档正文";
        StringBuilder buf = new StringBuilder();
        int blocks = 0;
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(file))) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                if (++blocks > MAX_DOCX_BLOCKS) {
                    throw new IllegalArgumentException("Word 文档段落/表格行超过上限（最多 " + MAX_DOCX_BLOCKS + " 块）");
                }
                String style = docxHeadingStyle(paragraph);
                if (style != null) {
                    if (!buf.toString().isBlank()) {
                        sections.add(new Section(anchor, path, buf.toString()));
                        buf.setLength(0);
                    }
                    int level = Math.min(6, Math.max(1, headingLevel(style)));
                    String title = paragraph.getText().trim();
                    if (title.isEmpty()) {
                        continue;
                    }
                    levels[level - 1] = title;
                    for (int i = level; i < 6; i++) {
                        levels[i] = null;
                    }
                    anchor = title;
                    path = joinHeadingPath(levels);
                } else if (!paragraph.getText().isBlank()) {
                    buf.append(paragraph.getText()).append('\n');
                }
            }
            for (XWPFTable table : document.getTables()) {
                for (var row : table.getRows()) {
                    if (++blocks > MAX_DOCX_BLOCKS) {
                        throw new IllegalArgumentException("Word 文档段落/表格行超过上限（最多 " + MAX_DOCX_BLOCKS + " 块）");
                    }
                    List<String> cells = new ArrayList<>();
                    row.getTableCells().forEach(cell -> cells.add(cell.getText().trim()));
                    buf.append(String.join(" | ", cells)).append('\n');
                }
            }
        }
        if (!buf.toString().isBlank()) {
            sections.add(new Section(anchor, path, buf.toString()));
        }
        return sections;
    }

    private static String docxHeadingStyle(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        if (style == null || style.isBlank()) {
            style = paragraph.getStyleID();
        }
        if (style == null || style.isBlank()) {
            return null;
        }
        String lower = style.toLowerCase(Locale.ROOT);
        if (lower.contains("heading") || style.contains("标题")) {
            return style;
        }
        return null;
    }

    private static int headingLevel(String style) {
        for (int i = 1; i <= 6; i++) {
            if (style.contains(String.valueOf(i))) {
                return i;
            }
        }
        return 1;
    }

    private static List<Section> parseXlsx(Path file) throws IOException {
        List<Section> sections = new ArrayList<>();
        try (XSSFWorkbook workbook = new XSSFWorkbook(Files.newInputStream(file))) {
            for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
                Sheet sheet = workbook.getSheetAt(i);
                StringBuilder text = new StringBuilder();
                int rows = 0;
                for (Row row : sheet) {
                    if (++rows > MAX_XLSX_ROWS_PER_SHEET) {
                        throw new IllegalArgumentException("工作表「" + sheet.getSheetName()
                                + "」行数超过上限（最多 " + MAX_XLSX_ROWS_PER_SHEET + " 行）");
                    }
                    int lastCell = Math.min(row.getLastCellNum(), MAX_XLSX_COLS);
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < lastCell; c++) {
                        Cell cell = row.getCell(c);
                        cells.add(cell == null ? "" : cell.toString().trim());
                    }
                    if (cells.stream().anyMatch(v -> !v.isBlank())) {
                        text.append(String.join(" | ", cells)).append('\n');
                    }
                }
                if (!text.isEmpty()) {
                    String anchor = "工作表: " + sheet.getSheetName();
                    sections.add(new Section(anchor, anchor, text.toString()));
                }
            }
        }
        return sections;
    }

    private static List<Section> parsePptx(Path file) throws IOException {
        List<Section> sections = new ArrayList<>();
        try (XMLSlideShow slideShow = new XMLSlideShow(Files.newInputStream(file))) {
            List<XSLFSlide> slides = slideShow.getSlides();
            if (slides.size() > MAX_PPTX_SLIDES) {
                throw new IllegalArgumentException("PPT 页数超过上限（最多 " + MAX_PPTX_SLIDES + " 页）");
            }
            int index = 0;
            for (XSLFSlide slide : slides) {
                index++;
                StringBuilder text = new StringBuilder();
                for (XSLFShape shape : slide.getShapes()) {
                    if (shape instanceof XSLFTextShape textShape) {
                        String value = textShape.getText();
                        if (value != null && !value.isBlank()) {
                            text.append(value.trim()).append('\n');
                        }
                    } else if (shape instanceof XSLFTable table) {
                        for (XSLFTableRow row : table.getRows()) {
                            List<String> cells = new ArrayList<>();
                            for (XSLFTableCell cell : row.getCells()) {
                                cells.add(cell.getText() == null ? "" : cell.getText().trim());
                            }
                            text.append(String.join(" | ", cells)).append('\n');
                        }
                    }
                }
                if (!text.toString().isBlank()) {
                    String anchor = "幻灯片 " + index;
                    sections.add(new Section(anchor, anchor, text.toString()));
                }
            }
        }
        return sections;
    }
}
