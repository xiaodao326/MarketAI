package com.marketai.backend.ai.datasource.custom;

import java.io.InputStream;

/**
 * 自定义上传文件解析器策略接口。
 * <p>
 * 各实现只负责把文件按格式解析为 {@link ParsedFile}，列映射与入库由上传服务完成。
 */
public interface CustomFileParser {

    /** 是否支持该文件名（按扩展名判断，大小写不敏感） */
    boolean supports(String filename);

    /**
     * 解析文件内容。不落临时文件，全部在内存中完成。
     *
     * @throws IllegalArgumentException 扩展名不支持、文件为空或超过行数上限
     */
    ParsedFile parse(InputStream in, String filename);
}
