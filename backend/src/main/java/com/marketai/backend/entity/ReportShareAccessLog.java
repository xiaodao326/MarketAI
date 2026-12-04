package com.marketai.backend.entity;

import com.baomidou.mybatisplus.annotation.IdType;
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
@TableName("report_share_access_logs")
public class ReportShareAccessLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long reportId;

    /** 分享 token */
    private String shareToken;

    /** 访问 IP */
    private String ip;

    /** User-Agent */
    private String userAgent;

    /** Referer */
    private String referer;

    /** success/password_required/password_invalid */
    private String status;

    private LocalDateTime createdAt;
}
