package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 用户级数据源配置实体 (data_source_user_config)
 * custom_config 为 JSON 列, 以原始字符串存储, 由 Service 层使用 ObjectMapper 解析。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("data_source_user_config")
public class DataSourceUserConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long sourceId;

    /** 该用户是否启用该数据源 */
    private Boolean enabled;

    /** 用户级配置 JSON 字符串, 敏感值加密存储 */
    private String customConfig;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
