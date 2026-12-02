package com.marketai.backend.service;

import com.marketai.backend.vo.datasource.CustomParseResultVO;
import com.marketai.backend.vo.datasource.CustomUploadResultVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * 自定义文件上传服务：解析预览与按列映射导入趋势数据。
 */
public interface CustomDataSourceService {

    /**
     * 解析上传文件，返回列名、前 10 行预览与总行数，不写库。
     */
    CustomParseResultVO parse(MultipartFile file);

    /**
     * 按列映射把文件数据导入当前项目的趋势数据。
     * <p>
     * 会校验项目归属与 {@code custom_upload} 数据源是否存在；非法行不阻断整批导入。
     *
     * @param userId           当前登录用户 ID
     * @param projectId        目标项目 ID
     * @param file             上传文件
     * @param columnMappingJson 列映射 JSON：{"keyword":"列名","value":"列名","date":"列名"}
     */
    CustomUploadResultVO upload(Long userId, Long projectId, MultipartFile file, String columnMappingJson);
}
