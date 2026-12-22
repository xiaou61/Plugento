package io.github.xiaou61.plugento.knowledge.parse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.jsoup.Jsoup;

/** 知识文档解析：按格式抽取带锚点（标题/页码/工作表）的文本片段，并限制页数/行数/总字符数。 */
public final class DocumentParser {

    private static final int MAX_PDF_PAGES = 500;
    private static final int MAX_XLSX_ROWS_PER_SHEET = 20000;
    private static final int MAX_XLSX_COLS = 200;
    private static final int MAX_DOCX_BLOCKS = 5000;
    private static final int MAX_TOTAL_CHARS = 5_000_000;

    public record Section(String anchor, String text) {}

    private DocumentParser() {}

    public static List<Section> parse(Path file, String fileName) throws IOException {
        String name = fileName == null ? file.getFileName().toString() : fileName;
        String ext = extension(name);
        List<Section> sections = switch (ext) {
            case "md", "markdown" -> parseMarkdown(Files.readString(file, StandardCharsets.UTF_8));
            case "txt", "log" -> List.of(new Section("正文", Files.readString(file, StandardCharsets.UTF_8)));
            case "csv" -> List.of(new Section("CSV", Files.readString(file, StandardCharsets.UTF_8)));
            case "json" -> List.of(new Section("JSON", Files.readString(file, StandardCharsets.UTF_8)));
            case "html", "htm" -> List.of(new Section("正文",
                    Jsoup.parse(Files.readString(file, StandardCharsets.UTF_8)).body().text()));
            case "pdf" -> parsePdf(file);
            case "docx" -> parseDocx(file);
            case "xlsx" -> parseXlsx(file);
            default -> throw new IllegalArgumentException("不支持的文档类型：" + ext + "（支持 md/txt/csv/json/html/pdf/docx/xlsx）");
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
        String heading = "正文";
        StringBuilder buf = new StringBuilder();
        for (String line : text.split("\\R", -1)) {
            if (line.matches("^#{1,6}\\s+.*")) {
                if (!buf.isEmpty()) {
                    sections.add(new Section(heading, buf.toString()));
                    buf.setLength(0);
                }
                heading = line.replaceFirst("^#{1,6}\\s+", "").trim();
            } else {
                buf.append(line).append('\n');
            }
        }
        if (!buf.isEmpty()) {
            sections.add(new Section(heading, buf.toString()));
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
                    sections.add(new Section("第 " + page + " 页", text));
                }
            }
        }
        return sections;
    }

    private static List<Section> parseDocx(Path file) throws IOException {
        StringBuilder text = new StringBuilder();
        int blocks = 0;
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(file))) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                if (++blocks > MAX_DOCX_BLOCKS) {
                    throw new IllegalArgumentException("Word 文档段落/表格行超过上限（最多 " + MAX_DOCX_BLOCKS + " 块）");
                }
                if (!paragraph.getText().isBlank()) {
                    text.append(paragraph.getText()).append('\n');
                }
            }
            for (XWPFTable table : document.getTables()) {
                for (var row : table.getRows()) {
                    if (++blocks > MAX_DOCX_BLOCKS) {
                        throw new IllegalArgumentException("Word 文档段落/表格行超过上限（最多 " + MAX_DOCX_BLOCKS + " 块）");
                    }
                    List<String> cells = new ArrayList<>();
                    row.getTableCells().forEach(cell -> cells.add(cell.getText().trim()));
                    text.append(String.join(" | ", cells)).append('\n');
                }
            }
        }
        return List.of(new Section("文档正文", text.toString()));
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
                    sections.add(new Section("工作表: " + sheet.getSheetName(), text.toString()));
                }
            }
        }
        return sections;
    }
}
