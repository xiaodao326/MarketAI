package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.marketai.backend.handler.JsonMapTypeHandler;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName(value = "data_source_user_config", autoResultMap = true)
public class DataSourceUserConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private Long sourceId;
    private Boolean enabled;

    @TableField(typeHandler = JsonMapTypeHandler.class)
    private Map<String, Object> customConfig;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
