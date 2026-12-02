package com.marketai.backend.dto.datasource;

import lombok.Data;

import java.util.Map;

/**
 * 自定义上传请求（内部解析用）。
 * <p>
 * 前端 `columnMapping` 参数是列映射 JSON，形如
 * {@code {"keyword":"列名","value":"列名","date":"列名"}}；服务校验后封装为
 * {@code CustomUploadRequest} 再进入导入流程。
 */
@Data
public class CustomUploadRequest {

    /** 目标项目 ID */
    private Long projectId;

    /** 列映射：keyword/value/date -> 文件中的列名 */
    private Map<String, String> columnMapping;
}
