package com.marketai.backend.vo.datasource;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 自定义上传导入统计结果。
 * <p>
 * {@code skippedRows} 为被唯一索引忽略的重复行；{@code invalidRows} 为校验失败的行；
 * {@code errors} 最多保留前 100 条，仅用于展示。
 */
@Data
public class CustomUploadResultVO {

    /** 解析到的数据总行数（不含表头） */
    private int totalRows;

    /** 实际写入行数 */
    private int importedRows;

    /** 因重复被跳过（INSERT IGNORE）的行数 */
    private int skippedRows;

    /** 校验失败的行数 */
    private int invalidRows;

    /** 校验错误明细（最多 100 条） */
    private List<RowError> errors;

    /**
     * 单行校验错误。{@code row} 为数据行号，从 1 开始（表头不计）。
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RowError {
        private int row;
        private String message;
    }
}
