package com.joylin.waterkb.service;

import com.joylin.waterkb.common.exception.BizException;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.Parser;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Component;
import org.xml.sax.SAXException;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 文档文本抽取：按扩展名分派纯文本 / 表格 / Tika 解析器。
 */
@Component
public class DocumentTextExtractor {

    static {
        // POI 默认拒绝分配单条超过 100MB 的记录，放宽到 1.5GB
        org.apache.poi.util.IOUtils.setByteArrayMaxOverride(1_500_000_000);
    }

    /**
     * 纯文本类：直接按 UTF-8 读。
     */
    private static final Set<String> PLAIN_TEXT_EXTENSIONS = Set.of(
            "txt", "md", "markdown", "json", "geojson", "topojson", "xml", "yaml", "yml",
            "sql", "log", "ini", "properties", "java", "py", "js", "ts", "css");

    /**
     * 表格类：走表头语义解析。
     */
    private static final Set<String> TABLE_EXTENSIONS = Set.of("xls", "xlsx", "csv", "tsv");

    /**
     * Tika 解析类：富文本与办公文档。
     */
    private static final Set<String> TIKA_EXTENSIONS = Set.of(
            "pdf", "doc", "docx", "ppt", "pptx", "rtf", "odt", "ods", "odp",
            "html", "htm", "epub", "msg", "eml");

    /**
     * 图片：Tika 拿不到文本，走 OCR。
     */
    private static final Set<String> IMAGE_EXTENSIONS = Set.of(
            "png", "jpg", "jpeg", "bmp", "tif", "tiff", "gif", "webp");

    /**
     * 单工作表最多读取行数，防止超大表格把内存打爆。
     */
    private static final int MAX_SHEET_ROWS = 5000;

    /**
     * 单元格文本最长保留字符数。
     */
    private static final int MAX_CELL_CHARS = 500;

    /**
     * 单行最多读取列数。
     */
    private static final int MAX_COLUMNS = 100;

    private static final DataFormatter DATA_FORMATTER = new DataFormatter(Locale.CHINA);
    private static final Parser TIKA_PARSER = new AutoDetectParser();

    /**
     * 支持的全部扩展名。
     */
    public static Set<String> getSupportedExtensions() {
        Set<String> all = new LinkedHashSet<>(PLAIN_TEXT_EXTENSIONS);
        all.addAll(TABLE_EXTENSIONS);
        all.addAll(TIKA_EXTENSIONS);
        all.addAll(IMAGE_EXTENSIONS);
        return all;
    }

    /**
     * 按扩展名分派解析器；图片返回空串，由调用方决定是否 OCR。
     */
    public String extract(String fileName, byte[] bytes) throws IOException {
        String ext = extension(fileName);
        if (PLAIN_TEXT_EXTENSIONS.contains(ext)) {
            return readPlainText(bytes);
        }
        if (TABLE_EXTENSIONS.contains(ext)) {
            return switch (ext) {
                case "xls", "xlsx" -> extractExcel(bytes, ext);
                default -> extractDelimited(bytes, ext);
            };
        }
        if (TIKA_EXTENSIONS.contains(ext)) {
            return extractByTika(fileName, bytes);
        }
        if (IMAGE_EXTENSIONS.contains(ext)) {
            return "";
        }
        throw BizException.badRequest("暂不支持的文件格式：." + ext);
    }

    /**
     * 是否图片格式。
     */
    public boolean isImageExt(String ext) {
        return IMAGE_EXTENSIONS.contains(ext);
    }

    /**
     * 取文件扩展名（小写）。
     */
    public String extension(String fileName) {
        int i = fileName.lastIndexOf('.');
        return i < 0 ? "" : fileName.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 纯文本：UTF-8 解码并去掉 BOM。
     */
    private String readPlainText(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /**
     * Excel 解析：每个 sheet 单独成段，首行做表头，后续每行拼成「列名：值」。
     */
    private String extractExcel(byte[] bytes, String ext) throws IOException {
        Workbook workbook;
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            workbook = "xlsx".equals(ext) ? new XSSFWorkbook(in) : new HSSFWorkbook(in);
        }
        StringBuilder sb = new StringBuilder();
        try (workbook) {
            for (int s = 0; s < workbook.getNumberOfSheets(); s++) {
                Sheet sheet = workbook.getSheetAt(s);
                sb.append("【工作表：").append(sheet.getSheetName()).append("】\n");
                List<String> headers = null;
                int rowCount = 0;
                for (Row row : sheet) {
                    if (rowCount++ >= MAX_SHEET_ROWS) {
                        sb.append("（该工作表行数超过 ").append(MAX_SHEET_ROWS).append("，已截断）\n");
                        break;
                    }
                    List<String> values = readRow(row);
                    if (values.stream().allMatch(String::isBlank)) {
                        continue;
                    }
                    if (headers == null) {
                        headers = values;
                        continue;
                    }
                    sb.append(joinRow(headers, values)).append('\n');
                }
            }
        }
        return sb.toString();
    }

    /**
     * CSV/TSV 解析：保留表头语义，支持引号包裹与转义双引号。
     */
    private String extractDelimited(byte[] bytes, String ext) throws IOException {
        char sep = "tsv".equals(ext) ? '\t' : ',';
        String content = readPlainText(bytes);
        List<String> headers = null;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            while ((line = reader.readLine()) != null) {
                List<String> values = parseDelimitedLine(line, sep);
                if (values.stream().allMatch(String::isBlank)) {
                    continue;
                }
                if (headers == null) {
                    headers = values;
                    continue;
                }
                sb.append(joinRow(headers, values)).append('\n');
            }
        }
        return sb.toString();
    }

    /**
     * 带引号的 CSV 行解析（"" 表示一个字面双引号）。
     */
    private List<String> parseDelimitedLine(String line, char sep) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == sep && !inQuotes) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString().trim());
        return out;
    }

    /**
     * 读取一行所有单元格（用 DataFormatter 保留数字/日期的显示值）。
     */
    private List<String> readRow(Row row) {
        List<String> out = new ArrayList<>();
        int last = Math.min(row.getLastCellNum(), MAX_COLUMNS);
        for (int i = 0; i < last; i++) {
            Cell cell = row.getCell(i);
            String value = cell == null ? "" : DATA_FORMATTER.formatCellValue(cell);
            if (value.length() > MAX_CELL_CHARS) {
                value = value.substring(0, MAX_CELL_CHARS) + "…";
            }
            out.add(value.trim());
        }
        return out;
    }

    /**
     * 表头 + 值行拼接为「列名：值」文本。
     */
    private String joinRow(List<String> headers, List<String> values) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (values.get(i).isBlank()) {
                continue;
            }
            String header = i < headers.size() && !headers.get(i).isBlank() ? headers.get(i) : "列" + (i + 1);
            if (line.length() > 0) {
                line.append("，");
            }
            line.append(header).append("：").append(values.get(i));
        }
        return line.toString();
    }

    /**
     * Tika 统一解析：pdf/doc/docx/ppt/pptx/rtf/odt/html/epub 等富文档。
     */
    private String extractByTika(String fileName, byte[] bytes) throws IOException {
        // 限制输出 10MB：不限制时超大/畸形文档可撑爆 JVM 堆
        BodyContentHandler handler = new BodyContentHandler(10 * 1024 * 1024);
        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.RESOURCE_NAME_KEY, fileName);
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            TIKA_PARSER.parse(in, handler, metadata, new ParseContext());
        } catch (SAXException | TikaException e) {
            throw new IOException("文档解析失败：" + fileName + "（" + e.getMessage() + "）", e);
        }
        return handler.toString();
    }
}
