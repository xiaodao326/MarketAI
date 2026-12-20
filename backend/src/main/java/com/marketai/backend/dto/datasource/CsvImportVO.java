package com.marketai.backend.dto.datasource;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** CSV 自定义数据导入响应 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CsvImportVO {
    private Long projectId;
    private int importedCount;
    private int skippedCount;
    private List<String> warnings;
}
