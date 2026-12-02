package com.marketai.backend.ai.datasource.custom;

import com.opencsv.CSVReader;
import com.opencsv.exceptions.CsvValidationException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * CSV 上传解析器。
 * <p>
 * opencsv 读取，UTF-8，自动去除 UTF-8 BOM；第一行为表头，逗号分隔；最多 50,000 行。
 */
@Component
public class CsvFileParser implements CustomFileParser {

    /** 默认数据行上限（不含表头） */
    static final int DEFAULT_MAX_ROWS = 50_000;

    /** 列数上限，防止超宽文件造成内存放大 */
    static final int MAX_COLUMNS = 200;

    private static final String BOM = "\uFEFF";

    private final int maxRows;

    public CsvFileParser() {
        this(DEFAULT_MAX_ROWS);
    }

    /** 包级构造供单元测试注入小上限 */
    CsvFileParser(int maxRows) {
        this.maxRows = maxRows;
    }

    @Override
    public boolean supports(String filename) {
        return filename != null && filename.toLowerCase(Locale.ROOT).endsWith(".csv");
    }

    @Override
    public ParsedFile parse(InputStream in, String filename) {
        if (!supports(filename)) {
            throw new IllegalArgumentException("不支持的 CSV 文件名: " + filename);
        }
        try (CSVReader reader = new CSVReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String[] header = reader.readNext();
            if (header == null || header.length == 0) {
                throw new IllegalArgumentException("CSV 文件为空或缺少表头");
            }
            if (header.length > MAX_COLUMNS) {
                throw new IllegalArgumentException("CSV 列数超过上限 " + MAX_COLUMNS);
            }
            List<String> columns = new ArrayList<>(header.length);
            for (int i = 0; i < header.length; i++) {
                // BOM 只会出现在第一个单元格开头
                String name = i == 0 ? stripBom(header[0]) : header[i];
                columns.add(name == null ? "" : name.trim());
            }

            List<Map<String, String>> rows = new ArrayList<>();
            String[] line;
            while ((line = reader.readNext()) != null) {
                if (isBlankRow(line)) {
                    continue;
                }
                if (rows.size() >= maxRows) {
                    throw new IllegalArgumentException("CSV 数据行数超过上限 " + maxRows);
                }
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    row.put(columns.get(i), i < line.length && line[i] != null ? line[i] : "");
                }
                rows.add(row);
            }

            return ParsedFile.builder()
                    .fileType("csv")
                    .columns(columns)
                    .rows(rows)
                    .totalRows(rows.size())
                    .build();
        } catch (IOException | CsvValidationException e) {
            throw new IllegalArgumentException("CSV 解析失败: " + e.getMessage(), e);
        }
    }

    private static String stripBom(String value) {
        return value != null && value.startsWith(BOM) ? value.substring(BOM.length()) : value;
    }

    private static boolean isBlankRow(String[] line) {
        if (line == null) {
            return true;
        }
        for (String cell : line) {
            if (cell != null && !cell.isBlank()) {
                return false;
            }
        }
        return true;
    }
}
