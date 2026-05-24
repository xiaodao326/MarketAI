-- ============================================================
-- MarketAI Phase 1 扩展: 多数据源管理体系
-- 版本: 1.1.0
-- 创建时间: 2026-05-24
-- 说明:
--   1. data_sources           — 平台级数据源配置 (含 API Key, 健康状态)
--   2. data_source_user_config — 用户级数据源覆盖 (启用/禁用 + 用户自有 Key)
--   3. data_sync_logs         — 同步日志, 用于追溯每条洞察的来源
--   4. trend_data 扩展        — source_id / raw_data / confidence 字段
--   全部使用 IF NOT EXISTS 保证可重复执行 (匹配 init.sql 的 continue-on-error 策略)
-- ============================================================

-- ============================================================
-- 1. 数据源配置表 (平台级)
-- ============================================================
CREATE TABLE IF NOT EXISTS `data_sources` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `code`                 VARCHAR(50)  NOT NULL                COMMENT '数据源唯一编码: google_trends/baidu_index/weibo/twitter/g2/app_store/reddit/zhihu/custom_upload',
    `name`                 VARCHAR(100) NOT NULL                COMMENT '展示名称',
    `category`             VARCHAR(30)  NOT NULL                COMMENT '类别: search/social/review/custom',
    `enabled`              TINYINT(1)   NOT NULL DEFAULT 1      COMMENT '是否启用',
    `sync_interval_hours`  INT          NOT NULL DEFAULT 6      COMMENT '同步间隔(小时)',
    `config`               JSON                                  COMMENT '平台默认配置 (api_key/base_url 等, 敏感字段 AES 加密)',
    `status`               VARCHAR(20)  NOT NULL DEFAULT 'healthy' COMMENT '健康状态: healthy/warning/error/disabled',
    `consecutive_failures` INT          NOT NULL DEFAULT 0      COMMENT '连续失败次数',
    `last_health_check_at` DATETIME     DEFAULT NULL            COMMENT '上次健康检查时间',
    `last_sync_at`         DATETIME     DEFAULT NULL            COMMENT '上次同步时间',
    `created_at`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_code` (`code`),
    KEY `idx_category` (`category`),
    KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据源配置表';

-- ============================================================
-- 2. 用户级数据源配置 (覆盖平台默认)
-- ============================================================
CREATE TABLE IF NOT EXISTS `data_source_user_config` (
    `id`            BIGINT     NOT NULL AUTO_INCREMENT COMMENT '主键',
    `user_id`       BIGINT     NOT NULL                COMMENT '用户 ID',
    `source_id`     BIGINT     NOT NULL                COMMENT '数据源 ID',
    `enabled`       TINYINT(1) NOT NULL DEFAULT 1      COMMENT '该用户是否启用此数据源',
    `custom_config` JSON                                COMMENT '用户自有配置 (API Key 等, 敏感字段 AES 加密)',
    `created_at`    DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_source` (`user_id`, `source_id`),
    KEY `idx_source_id` (`source_id`),
    CONSTRAINT `fk_dsuc_user_id`   FOREIGN KEY (`user_id`)   REFERENCES `users`(`id`)         ON DELETE CASCADE,
    CONSTRAINT `fk_dsuc_source_id` FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户级数据源配置表';

-- ============================================================
-- 3. 数据同步日志
-- ============================================================
CREATE TABLE IF NOT EXISTS `data_sync_logs` (
    `id`             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键',
    `source_id`      BIGINT      NOT NULL                COMMENT '数据源 ID',
    `project_id`     BIGINT      DEFAULT NULL            COMMENT '项目 ID (项目级同步时填充, 健康检查/全量为 NULL)',
    `sync_type`      VARCHAR(20) NOT NULL                COMMENT '触发方式: scheduled/manual/triggered',
    `status`         VARCHAR(20) NOT NULL                COMMENT '执行结果: success/failed/partial',
    `records_count`  INT         NOT NULL DEFAULT 0      COMMENT '本次写入条数',
    `error_message`  TEXT        DEFAULT NULL            COMMENT '失败原因 (success 时为 NULL)',
    `duration_ms`    INT         NOT NULL DEFAULT 0      COMMENT '总耗时 (毫秒)',
    `started_at`     DATETIME    NOT NULL                COMMENT '开始时间',
    `completed_at`   DATETIME    DEFAULT NULL            COMMENT '结束时间',
    PRIMARY KEY (`id`),
    KEY `idx_source_started` (`source_id`, `started_at`),
    KEY `idx_project_id` (`project_id`),
    KEY `idx_status` (`status`),
    CONSTRAINT `fk_dsl_source_id` FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据同步日志';

-- ============================================================
-- 4. trend_data 扩展字段
--   - source_id  : 外键回写, 便于按数据源聚合
--   - raw_data   : 原始数据 JSON 备份, 排查数据质量
--   - confidence : 可信度 0-1, 用于洞察加权
--   MySQL 不支持 ADD COLUMN IF NOT EXISTS, 用存储过程实现幂等
-- ============================================================
DROP PROCEDURE IF EXISTS `marketai_add_trend_data_columns`;
DELIMITER //
CREATE PROCEDURE `marketai_add_trend_data_columns`()
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = 'trend_data' AND column_name = 'source_id') THEN
        ALTER TABLE `trend_data` ADD COLUMN `source_id` BIGINT DEFAULT NULL COMMENT '数据源 ID (外键到 data_sources)';
        ALTER TABLE `trend_data` ADD INDEX `idx_source_id` (`source_id`);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = 'trend_data' AND column_name = 'raw_data') THEN
        ALTER TABLE `trend_data` ADD COLUMN `raw_data` JSON DEFAULT NULL COMMENT '原始数据备份';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_schema = DATABASE() AND table_name = 'trend_data' AND column_name = 'confidence') THEN
        ALTER TABLE `trend_data` ADD COLUMN `confidence` DECIMAL(3,2) DEFAULT 1.00 COMMENT '数据可信度 0-1';
    END IF;
END //
DELIMITER ;
CALL `marketai_add_trend_data_columns`();
DROP PROCEDURE IF EXISTS `marketai_add_trend_data_columns`;

-- ============================================================
-- 5. 内置数据源 seed
--   首次运行时插入 9 个标准数据源, 后续运行 INSERT IGNORE 跳过
--   config 字段 (敏感) 留空: 由 DataSourceRegistry 启动时从 application.yml 默认值合并
-- ============================================================
INSERT IGNORE INTO `data_sources`
    (`code`,            `name`,        `category`, `enabled`, `sync_interval_hours`, `config`,           `status`) VALUES
    ('google_trends',   'Google 趋势', 'search',   1,         6,                     JSON_OBJECT(),      'healthy'),
    ('baidu_index',     '百度指数',    'search',   1,         6,                     JSON_OBJECT(),      'healthy'),
    ('weibo',           '微博热搜',    'social',   1,         6,                     JSON_OBJECT(),      'healthy'),
    ('twitter',         'Twitter/X',   'social',   0,         12,                    JSON_OBJECT(),      'disabled'),
    ('reddit',          'Reddit',      'social',   0,         12,                    JSON_OBJECT(),      'disabled'),
    ('zhihu',           '知乎',        'social',   1,         12,                    JSON_OBJECT(),      'healthy'),
    ('g2',              'G2 评测',     'review',   0,         24,                    JSON_OBJECT(),      'disabled'),
    ('app_store',       'App Store',   'review',   0,         24,                    JSON_OBJECT(),      'disabled'),
    ('custom_upload',   '自定义上传',  'custom',   1,         0,                     JSON_OBJECT(),      'healthy');
