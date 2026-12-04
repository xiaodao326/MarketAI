-- ============================================================
-- 增量迁移: 报告导出与分享 (2026-12-04)
-- 1. 新增 report_export_tasks 报告导出任务表
-- 2. 新增 report_share_access_logs 报告分享访问日志表
--
-- 使用方式:
--   mysql -u root -p marketai < migrations/2026-12-04-report-export-share.sql
--
-- 幂等性: 建表使用 CREATE TABLE IF NOT EXISTS, 重复执行不会报错。
-- 生产环境需手动执行本脚本。
-- ============================================================

-- 脚本包含中文注释, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

-- ============================================================
-- 1. 报告导出任务
-- ============================================================
CREATE TABLE IF NOT EXISTS `report_export_tasks` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '导出任务主键',
    `user_id`         BIGINT       NOT NULL COMMENT '任务所有者',
    `report_id`       BIGINT       NOT NULL COMMENT '报告 ID',
    `format`          VARCHAR(20)  NOT NULL COMMENT 'pdf/ppt/excel',
    `report_snapshot` JSON         NOT NULL COMMENT '请求时报告快照',
    `options`         JSON         NOT NULL COMMENT '导出选项',
    `status`          VARCHAR(20)  NOT NULL DEFAULT 'pending' COMMENT 'pending/running/completed/failed',
    `progress`        INT          NOT NULL DEFAULT 0 COMMENT '0-100',
    `file_name`       VARCHAR(255) DEFAULT NULL COMMENT '下载文件名',
    `file_path`       VARCHAR(500) DEFAULT NULL COMMENT '服务端路径',
    `file_size`       BIGINT       DEFAULT NULL COMMENT '字节',
    `download_token`  VARCHAR(64)  DEFAULT NULL COMMENT '下载 token',
    `error_message`   TEXT         COMMENT '失败原因',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `completed_at`    DATETIME     DEFAULT NULL,
    `expires_at`      DATETIME     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_export_download_token` (`download_token`),
    KEY `idx_report_export_user_created` (`user_id`, `created_at`),
    KEY `idx_report_export_report` (`report_id`),
    KEY `idx_report_export_status` (`status`),
    CONSTRAINT `fk_report_export_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_report_export_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告导出任务表';

-- ============================================================
-- 2. 报告分享访问日志
-- ============================================================
CREATE TABLE IF NOT EXISTS `report_share_access_logs` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志主键',
    `report_id`   BIGINT       NOT NULL COMMENT '报告 ID',
    `share_token` VARCHAR(64)  NOT NULL COMMENT '分享 token',
    `ip`          VARCHAR(45)  DEFAULT NULL COMMENT '访问 IP',
    `user_agent`  VARCHAR(500) DEFAULT NULL COMMENT 'User-Agent',
    `referer`     VARCHAR(500) DEFAULT NULL COMMENT 'Referer',
    `status`      VARCHAR(20)  NOT NULL COMMENT 'success/password_required/password_invalid',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_share_log_report_created` (`report_id`, `created_at`),
    KEY `idx_share_log_token_created` (`share_token`, `created_at`),
    CONSTRAINT `fk_share_log_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告分享访问日志表';
