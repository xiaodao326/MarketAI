package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("reports")
public class Report {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 报告创建者 (保留作为审计) */
    private Long userId;

    /** 所属团队 ID, 资源归属与权限隔离依据 */
    private Long teamId;

    private Long projectId;

    private String title;

    /** 允许更新为空（清空模板关联） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateCode;

    /** 允许更新为空（清空描述） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /** 封面配置: {subtitle,brandLogo,brandColor} */
    private String coverConfig;

    /** 报告内容块数组 JSON */
    private String blocks;

    /** 报告设置: {showDataSources,showCharts,showLogo} */
    private String settings;

    /** draft/published/archived */
    private String status;

    /** 允许更新为空（关闭分享时清空 token） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String shareToken;

    /** 分享密码 BCrypt 哈希，允许更新为空（关闭分享/清除密码） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sharePassword;

    /** view/comment/edit */
    private String sharePermission;

    private Integer version;

    private LocalDateTime createdAt;

    /** 更新时间由数据库 ON UPDATE CURRENT_TIMESTAMP 维护，避免 JVM 时区与数据库不一致 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime updatedAt;
}
