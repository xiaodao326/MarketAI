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
@TableName("report_schedules")
public class ReportSchedule {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long reportId;

    private Boolean enabled;

    /** Spring cron 表达式 */
    private String cronExpression;

    private LocalDateTime lastRunAt;

    private LocalDateTime nextRunAt;

    /** 通知渠道: ["email","slack","wechat_work"] */
    private String notificationChannels;

    /** 邮箱/webhook URL 列表 */
    private String notificationTargets;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
