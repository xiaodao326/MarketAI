package com.marketai.backend.ai.datasource.custom;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * 自定义上传文件的解析结果。
 * <p>
 * {@code fileType} 为扩展名（csv/xlsx/xls/json）；{@code columns} 为表头列名；
 * {@code rows} 为数据行（表头不计入）；{@code totalRows} 等于数据行数。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ParsedFile {
    private String fileType;
    private List<String> columns;
    private List<Map<String, String>> rows;
    private int totalRows;
}
