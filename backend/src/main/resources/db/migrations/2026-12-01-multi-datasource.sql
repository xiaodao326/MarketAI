-- ============================================================
-- 增量迁移: 多数据源管理体系 (2026-12-01)
-- 适用于已运行 init.sql 的数据库,补齐数据源配置表、用户级配置表、
-- 同步日志表,并为 trend_data 增加来源追踪列与外键
--
-- 使用方式:
--   mysql -u root -p marketai < migrations/2026-12-01-multi-datasource.sql
--
-- 幂等性: 新表使用 CREATE TABLE IF NOT EXISTS, 新列通过存储过程检测,
-- 外键通过查询 INFORMATION_SCHEMA.TABLE_CONSTRAINTS 检测, 重复执行不会报错
-- ============================================================

-- ---- 1. 新建 data_sources 表 (全局数据源配置) --------------------
CREATE TABLE IF NOT EXISTS `data_sources` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '数据源主键',
    `code`                  VARCHAR(50)  NOT NULL                COMMENT '唯一编码, 与连接器 getSourceName() 对应',
    `name`                  VARCHAR(100) NOT NULL                COMMENT '显示名称',
    `category`              VARCHAR(30)  NOT NULL                COMMENT '分类: search/social/review/custom',
    `enabled`               TINYINT(1)   NOT NULL DEFAULT 1      COMMENT '是否启用',
    `sync_interval_hours`   INT          NOT NULL DEFAULT 6      COMMENT '基础同步间隔(小时)',
    `config`                JSON                                  COMMENT '数据源配置, 敏感值加密存储',
    `status`                VARCHAR(20)  NOT NULL DEFAULT 'healthy' COMMENT 'healthy/warning/error/disabled',
    `last_health_check_at`  DATETIME     DEFAULT NULL            COMMENT '最后健康检查时间',
    `last_sync_at`          DATETIME     DEFAULT NULL            COMMENT '最后同步开始时间',
    `created_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_data_sources_code` (`code`),
    KEY `idx_data_sources_status` (`status`),
    KEY `idx_data_sources_enabled` (`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据源配置表';

-- ---- 2. 新建 data_source_user_config 表 (用户级数据源配置) --------
CREATE TABLE IF NOT EXISTS `data_source_user_config` (
    `id`            BIGINT      NOT NULL AUTO_INCREMENT,
    `user_id`       BIGINT      NOT NULL,
    `source_id`     BIGINT      NOT NULL,
    `enabled`       TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '该用户是否启用该数据源',
    `custom_config` JSON                    COMMENT '用户级配置, 敏感值加密存储',
    `created_at`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`    DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_source` (`user_id`, `source_id`),
    KEY `idx_user_source_source_id` (`source_id`),
    CONSTRAINT `fk_dsuc_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_dsuc_source_id` FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户级数据源配置表';

-- ---- 3. 新建 data_sync_logs 表 (同步日志) -----------------------
CREATE TABLE IF NOT EXISTS `data_sync_logs` (
    `id`            BIGINT       NOT NULL AUTO_INCREMENT,
    `source_id`     BIGINT       NOT NULL,
    `project_id`    BIGINT       DEFAULT NULL COMMENT '项目级同步时填写, 全量同步为 NULL',
    `sync_type`     VARCHAR(20)  NOT NULL COMMENT 'scheduled/manual/triggered',
    `status`        VARCHAR(20)  NOT NULL COMMENT 'success/failed/partial',
    `records_count` INT          NOT NULL DEFAULT 0,
    `error_message` TEXT         DEFAULT NULL,
    `duration_ms`   INT          NOT NULL DEFAULT 0,
    `started_at`    DATETIME     NOT NULL,
    `completed_at`  DATETIME     NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_dsl_source_started` (`source_id`, `started_at`),
    KEY `idx_dsl_started` (`started_at`),
    KEY `idx_dsl_project_id` (`project_id`),
    CONSTRAINT `fk_dsl_source_id` FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_dsl_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据同步日志表';

-- ---- 4. trend_data 表新增来源追踪列 ------------------------------
DELIMITER //

DROP PROCEDURE IF EXISTS `add_column_if_not_exists` //
CREATE PROCEDURE `add_column_if_not_exists`(
    IN tbl VARCHAR(64),
    IN col VARCHAR(64),
    IN col_def TEXT
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
         WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col
    ) THEN
        SET @sql = CONCAT('ALTER TABLE `', tbl, '` ADD COLUMN `', col, '` ', col_def);
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END //

DELIMITER ;

CALL add_column_if_not_exists('trend_data', 'source_id',  'BIGINT NULL COMMENT ''数据源 ID''');
CALL add_column_if_not_exists('trend_data', 'raw_data',   'JSON NULL COMMENT ''原始数据备份''');
CALL add_column_if_not_exists('trend_data', 'confidence', 'DECIMAL(3,2) NULL COMMENT ''数据可信度 0-1''');

DROP PROCEDURE IF EXISTS `add_column_if_not_exists`;

-- ---- 5. trend_data 表新增 source_id 外键 ------------------------
DELIMITER //

DROP PROCEDURE IF EXISTS `add_fk_if_not_exists` //
CREATE PROCEDURE `add_fk_if_not_exists`(
    IN tbl VARCHAR(64),
    IN fk_name VARCHAR(64),
    IN fk_def TEXT
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
         WHERE CONSTRAINT_SCHEMA = DATABASE()
           AND TABLE_NAME = tbl
           AND CONSTRAINT_NAME = fk_name
           AND CONSTRAINT_TYPE = 'FOREIGN KEY'
    ) THEN
        SET @sql = CONCAT('ALTER TABLE `', tbl, '` ADD CONSTRAINT `', fk_name, '` ', fk_def);
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END //

DELIMITER ;

CALL add_fk_if_not_exists('trend_data', 'fk_trend_data_source_id',
    'FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE SET NULL');

DROP PROCEDURE IF EXISTS `add_fk_if_not_exists`;

-- ---- 6. trend_data 幂等新增索引 ---------------------------------
-- 修复旧版 init.sql 使用 CREATE INDEX IF NOT EXISTS (MySQL 8 不支持) 导致
-- 新库缺失 uk_trend_data / idx_trend_project_source_metric_date 的问题。
-- 通过 INFORMATION_SCHEMA.STATISTICS 检测同名索引, 重复执行不会报错。
DELIMITER //

DROP PROCEDURE IF EXISTS `add_index_if_not_exists` //
CREATE PROCEDURE `add_index_if_not_exists`(
    IN tbl VARCHAR(64),
    IN idx_name VARCHAR(64),
    IN idx_def TEXT
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
         WHERE TABLE_SCHEMA = DATABASE()
           AND TABLE_NAME = tbl
           AND INDEX_NAME = idx_name
    ) THEN
        SET @sql = CONCAT('ALTER TABLE `', tbl, '` ADD ', idx_def);
        PREPARE stmt FROM @sql;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END //

DELIMITER ;

-- 建唯一索引前先清理重复行: 旧版 MySQL 8 库从未成功创建过 uk_trend_data,
-- 可能已积累重复的 (project_id, keyword, source, metric_type, data_date) 记录,
-- 直接 ADD UNIQUE KEY 会报 1062 并导致迁移中断。
-- 唯一索引使用 keyword(50) 前缀, 所以按 LEFT(keyword, 50) 判重;
-- 每组重复保留 id 最小的一行, 与 INSERT IGNORE 保留首条的行为一致。
DELETE t1 FROM `trend_data` t1
JOIN `trend_data` t2
  ON t1.id > t2.id
 AND t1.project_id = t2.project_id
 AND LEFT(t1.keyword, 50) = LEFT(t2.keyword, 50)
 AND t1.source = t2.source
 AND t1.metric_type = t2.metric_type
 AND t1.data_date = t2.data_date;

CALL add_index_if_not_exists('trend_data', 'uk_trend_data',
    'UNIQUE KEY `uk_trend_data` (`project_id`, `keyword`(50), `source`, `metric_type`, `data_date`)');

CALL add_index_if_not_exists('trend_data', 'idx_trend_project_source_metric_date',
    'KEY `idx_trend_project_source_metric_date` (`project_id`, `source`, `metric_type`, `data_date`)');

-- 统计查询按 started_at 过滤, 为已存在的 data_sync_logs 补齐索引
CALL add_index_if_not_exists('data_sync_logs', 'idx_dsl_started',
    'KEY `idx_dsl_started` (`started_at`)');

DROP PROCEDURE IF EXISTS `add_index_if_not_exists`;
