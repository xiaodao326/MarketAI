package com.marketai.backend.vo.datasource;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 自定义上传文件解析预览结果。
 * <p>
 * 只解析、不写库；{@code preview} 最多返回前 10 行。
 */
@Data
public class CustomParseResultVO {

    /** 文件类型：csv/xlsx/xls/json */
    private String fileType;

    /** 表头列名 */
    private List<String> columns;

    /** 前 10 行数据预览 */
    private List<Map<String, String>> preview;

    /** 数据总行数（不含表头） */
    private int totalRows;
}
