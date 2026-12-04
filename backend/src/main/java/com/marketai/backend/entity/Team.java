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
 * 团队实体 (teams)
 * brand_config 为 JSON 列, 以原始字符串存储, 由 Service 层使用 ObjectMapper 解析。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("teams")
public class Team {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 团队名称 */
    private String name;

    /** 团队描述 */
    private String description;

    /** 团队所有者用户 ID, 始终为 admin 且不可移除 */
    private Long ownerUserId;

    /** 套餐: free/growth/enterprise */
    private String plan;

    /** 品牌配置 JSON: {logo,primaryColor,watermark} */
    private String brandConfig;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
