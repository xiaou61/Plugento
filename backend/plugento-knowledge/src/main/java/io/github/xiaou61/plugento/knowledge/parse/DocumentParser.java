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

/** 知识文档解析：按格式抽取带锚点（标题/页码/工作表）的文本片段。 */
public final class DocumentParser {

    public record Section(String anchor, String text) {}

    private DocumentParser() {}

    public static List<Section> parse(Path file, String fileName) throws IOException {
        String name = fileName == null ? file.getFileName().toString() : fileName;
        String ext = extension(name);
        return switch (ext) {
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
        try (XWPFDocument document = new XWPFDocument(Files.newInputStream(file))) {
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                if (!paragraph.getText().isBlank()) {
                    text.append(paragraph.getText()).append('\n');
                }
            }
            for (XWPFTable table : document.getTables()) {
                for (var row : table.getRows()) {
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
                for (Row row : sheet) {
                    List<String> cells = new ArrayList<>();
                    for (int c = 0; c < row.getLastCellNum(); c++) {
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
