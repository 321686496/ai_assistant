package com.aiinterview.v2.knowledge.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 解析 txt/md/pdf/docx 为纯文本；docx 标题样式会转成 Markdown #，供切片器识别层级。
 */
@Component
public class DocumentParser {

    public String extract(String filename, byte[] bytes) throws Exception {
        String type = fileType(filename);
        return switch (type) {
            case "pdf" -> pdf(bytes);
            case "docx" -> docx(bytes);
            default -> text(bytes);
        };
    }

    public static String fileType(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean supported(String type) {
        return type.equals("txt") || type.equals("md") || type.equals("markdown")
                || type.equals("pdf") || type.equals("docx");
    }

    private String pdf(byte[] bytes) throws Exception {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            return stripper.getText(document);
        }
    }

    private String docx(byte[] bytes) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            for (IBodyElement element : document.getBodyElements()) {
                if (element instanceof XWPFParagraph paragraph) {
                    String text = paragraph.getText();
                    if (text == null || text.isBlank()) {
                        continue;
                    }
                    int level = headingLevel(paragraph);
                    if (level > 0) {
                        builder.append("#".repeat(level)).append(' ').append(text.strip()).append('\n');
                    } else {
                        builder.append(text.strip()).append('\n');
                    }
                } else if (element instanceof XWPFTable table) {
                    for (XWPFTableRow row : table.getRows()) {
                        String line = row.getTableCells().stream()
                                .map(cell -> cell.getText() == null ? "" : cell.getText().strip())
                                .reduce((a, b) -> a + " | " + b).orElse("");
                        if (!line.isBlank()) {
                            builder.append(line).append('\n');
                        }
                    }
                }
            }
        }
        return builder.toString();
    }

    private String text(byte[] bytes) {
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        long replacements = utf8.chars().filter(c -> c == 0xFFFD).count();
        if (replacements > Math.max(3, utf8.length() / 200)) {
            try {
                return new String(bytes, Charset.forName("GB18030"));
            } catch (Exception ignored) {
                return utf8;
            }
        }
        return utf8;
    }

    private int headingLevel(XWPFParagraph paragraph) {
        String style = paragraph.getStyle();
        if (style == null) {
            return 0;
        }
        String normalized = style.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("heading") || normalized.startsWith("标题")) {
            for (int i = 1; i <= 6; i++) {
                if (normalized.endsWith(String.valueOf(i))) {
                    return i;
                }
            }
            return 1;
        }
        return 0;
    }
}
