-- ============================================================
-- 增量迁移: 报告系统 (2026-12-03)
-- 1. 新增 reports / report_versions / report_schedules / report_templates 四张表
-- 2. 写入三套内置报告模板种子数据
--
-- 使用方式:
--   mysql -u root -p marketai < migrations/2026-12-03-report-system.sql
--
-- 幂等性: 建表使用 CREATE TABLE IF NOT EXISTS, 种子使用 INSERT IGNORE,
-- 重复执行不会报错。生产环境需手动执行本脚本。
-- ============================================================

-- 脚本包含中文注释与模板内容, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

-- ============================================================
-- 8. 报告系统
-- ============================================================
CREATE TABLE IF NOT EXISTS `reports` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '报告主键',
    `user_id`          BIGINT       NOT NULL COMMENT '报告所有者',
    `project_id`       BIGINT       NOT NULL COMMENT '关联项目',
    `title`            VARCHAR(200) NOT NULL COMMENT '报告标题',
    `template_code`    VARCHAR(50)  DEFAULT NULL COMMENT '来源模板编码',
    `description`      TEXT         COMMENT '报告描述',
    `cover_config`     JSON         COMMENT '封面配置: {subtitle,brandLogo,brandColor}',
    `blocks`           JSON         NOT NULL COMMENT '报告内容块数组',
    `settings`         JSON         COMMENT '报告设置: {showDataSources,showCharts,showLogo}',
    `status`           VARCHAR(20)  NOT NULL DEFAULT 'draft' COMMENT 'draft/published/archived',
    `share_token`      VARCHAR(64)  DEFAULT NULL COMMENT '分享 token',
    `share_password`   VARCHAR(255) DEFAULT NULL COMMENT '分享密码 BCrypt 哈希',
    `share_permission` VARCHAR(20)  NOT NULL DEFAULT 'view' COMMENT 'view/comment/edit',
    `version`          INT          NOT NULL DEFAULT 1 COMMENT '编辑版本号',
    `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_reports_share_token` (`share_token`),
    KEY `idx_reports_user_updated` (`user_id`, `updated_at`),
    KEY `idx_reports_project` (`project_id`),
    KEY `idx_reports_status` (`status`),
    CONSTRAINT `fk_reports_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_reports_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告主表';

CREATE TABLE IF NOT EXISTS `report_versions` (
    `id`                   BIGINT      NOT NULL AUTO_INCREMENT COMMENT '版本主键',
    `report_id`            BIGINT      NOT NULL COMMENT '报告 ID',
    `version`              INT         NOT NULL COMMENT '报告版本号',
    `blocks`               JSON        NOT NULL COMMENT '该版本完整 blocks 快照',
    `changed_by`           VARCHAR(20) NOT NULL COMMENT 'manual/ai/scheduled',
    `change_description`   TEXT        COMMENT '变更说明',
    `created_by_user_id`   BIGINT      DEFAULT NULL COMMENT '创建者, AI/定时任务可为空',
    `created_at`           DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_versions_report_version` (`report_id`, `version`),
    CONSTRAINT `fk_report_versions_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_report_versions_user_id` FOREIGN KEY (`created_by_user_id`) REFERENCES `users`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告版本快照表';

CREATE TABLE IF NOT EXISTS `report_schedules` (
    `id`                     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '定时配置主键',
    `report_id`              BIGINT       NOT NULL COMMENT '报告 ID',
    `enabled`                TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    `cron_expression`        VARCHAR(100) NOT NULL COMMENT 'Spring cron 表达式',
    `last_run_at`            DATETIME     DEFAULT NULL COMMENT '最后执行时间',
    `next_run_at`            DATETIME     DEFAULT NULL COMMENT '下次执行时间',
    `notification_channels`  JSON         COMMENT '通知渠道: ["email","slack","wechat_work"]',
    `notification_targets`   JSON         COMMENT '邮箱/webhook URL 列表',
    `created_at`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_schedules_report_id` (`report_id`),
    CONSTRAINT `fk_report_schedules_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告定时生成配置表';

CREATE TABLE IF NOT EXISTS `report_templates` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '模板主键',
    `code`            VARCHAR(50)  NOT NULL COMMENT '模板编码',
    `name`            VARCHAR(100) NOT NULL COMMENT '模板名称',
    `description`     TEXT         COMMENT '模板描述',
    `page_count`      INT          NOT NULL DEFAULT 1 COMMENT '页数',
    `default_blocks`  JSON         NOT NULL COMMENT '默认 blocks',
    `thumbnail_url`   VARCHAR(500) DEFAULT NULL COMMENT '缩略图 URL',
    `is_premium`      TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否付费模板',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_templates_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告模板表';

INSERT IGNORE INTO `report_templates`
    (`code`, `name`, `description`, `page_count`, `default_blocks`, `thumbnail_url`, `is_premium`)
VALUES
('full_analysis', '完整市场分析', '覆盖市场评分、趋势、画像、痛点与机会的完整报告', 12,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":""},"data":{}},{"id":"score","type":"score","order":1,"config":{},"data":{}},{"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"30d","chartType":"line"},"data":{}},{"id":"bar","type":"bar_chart","order":3,"config":{"metrics":["search"]},"data":{}},{"id":"pie","type":"pie_chart","order":4,"config":{"metric":"social"},"data":{}},{"id":"radar","type":"radar","order":5,"config":{},"data":{}},{"id":"persona","type":"persona","order":6,"config":{},"data":{}},{"id":"pain","type":"pain_points","order":7,"config":{},"data":{}},{"id":"opportunity","type":"opportunity_grid","order":8,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":9,"config":{"content":"","autoRefresh":false},"data":{}},{"id":"text","type":"rich_text","order":10,"config":{"html":""},"data":{}}]',
 NULL, 0),
('investor_brief', '投资人简报', '面向投资人的精简市场简报', 4,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":"投资简报"},"data":{}},{"id":"score","type":"score","order":1,"config":{},"data":{}},{"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"90d","chartType":"line"},"data":{}},{"id":"opportunity","type":"opportunity_grid","order":3,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}]',
 NULL, 1),
('competitor_quickview', '竞品速览', '竞品格局与差异点速览', 3,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":"竞品速览"},"data":{}},{"id":"bar","type":"bar_chart","order":1,"config":{"metrics":["social"]},"data":{}},{"id":"radar","type":"radar","order":2,"config":{},"data":{}},{"id":"table","type":"table","order":3,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}]',
 NULL, 0);
