package com.marketai.backend.dto.datasource;

import lombok.Data;

import java.util.List;

@Data
public class TriggerSyncRequest {
    /** 项目 ID; 必填 */
    private Long projectId;
    /** 关键词列表; 为空时使用项目配置的全部关键词 */
    private List<String> keywords;
}
