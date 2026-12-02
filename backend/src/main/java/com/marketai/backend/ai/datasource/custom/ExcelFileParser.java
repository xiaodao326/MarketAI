package com.marketai.backend.ai.datasource.custom;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Excel 上传解析器（.xls / .xlsx）。
 * <p>
 * POI {@link WorkbookFactory} 统一读取两种格式；只解析第一个 sheet，第一行为表头；
 * 单元格用 {@link DataFormatter} 转字符串，日期单元格统一格式化为 {@code yyyy-MM-dd}；
 * 最多 50,000 行。不解析公式、不执行宏。
 */
@Component
public class ExcelFileParser implements CustomFileParser {

    /** 默认数据行上限（不含表头） */
    static final int DEFAULT_MAX_ROWS = 50_000;

    /** 列数上限，防止超宽文件造成内存放大 */
    static final int MAX_COLUMNS = 200;

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    @Override
    public boolean supports(String filename) {
        if (filename == null) {
            return false;
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        return lower.endsWith(".xlsx") || lower.endsWith(".xls");
    }

    @Override
    public ParsedFile parse(InputStream in, String filename) {
        if (!supports(filename)) {
            throw new IllegalArgumentException("不支持的 Excel 文件名: " + filename);
        }
        String fileType = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        DataFormatter formatter = new DataFormatter();

        try (Workbook workbook = WorkbookFactory.create(in)) {
            if (workbook.getNumberOfSheets() == 0) {
                throw new IllegalArgumentException("Excel 文件没有工作表");
            }
            Sheet sheet = workbook.getSheetAt(0);
            Row headerRow = sheet.getRow(sheet.getFirstRowNum());
            if (headerRow == null) {
                throw new IllegalArgumentException("Excel 文件为空或缺少表头");
            }
            if (headerRow.getLastCellNum() > MAX_COLUMNS) {
                throw new IllegalArgumentException("Excel 列数超过上限 " + MAX_COLUMNS);
            }

            List<String> columns = new ArrayList<>();
            for (int i = 0; i < headerRow.getLastCellNum(); i++) {
                columns.add(cellText(headerRow.getCell(i), formatter).trim());
            }

            List<Map<String, String>> rows = new ArrayList<>();
            for (int rowIndex = headerRow.getRowNum() + 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (isBlankRow(row, formatter)) {
                    continue;
                }
                if (rows.size() >= DEFAULT_MAX_ROWS) {
                    throw new IllegalArgumentException("Excel 数据行数超过上限 " + DEFAULT_MAX_ROWS);
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    values.put(columns.get(i), cellText(row.getCell(i), formatter));
                }
                rows.add(values);
            }

            return ParsedFile.builder()
                    .fileType(fileType)
                    .columns(columns)
                    .rows(rows)
                    .totalRows(rows.size())
                    .build();
        } catch (IOException e) {
            throw new IllegalArgumentException("Excel 解析失败: " + e.getMessage(), e);
        }
    }

    /** 日期单元格按 yyyy-MM-dd 输出, 其他单元格交给 DataFormatter */
    private static String cellText(Cell cell, DataFormatter formatter) {
        if (cell == null) {
            return "";
        }
        if (cell.getCellType() == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toLocalDate().format(DATE_FORMAT);
        }
        return formatter.formatCellValue(cell);
    }

    private static boolean isBlankRow(Row row, DataFormatter formatter) {
        if (row == null) {
            return true;
        }
        for (int i = 0; i < row.getLastCellNum(); i++) {
            if (!cellText(row.getCell(i), formatter).isBlank()) {
                return false;
            }
        }
        return true;
    }
}
