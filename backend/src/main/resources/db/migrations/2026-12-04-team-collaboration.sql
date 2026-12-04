-- ============================================================
-- 增量迁移: 团队协作与权限体系 (2026-12-04)
-- 1. 新增 teams / team_members / team_invitations 三张表
-- 2. projects / reports 增加 team_id (先 nullable -> 回填 -> NOT NULL)
-- 3. 为每个没有 owner 团队的用户创建默认团队, 并把现有项目/报告归入该团队
--
-- 使用方式:
--   mysql -u root -p marketai < migrations/2026-12-04-team-collaboration.sql
--
-- 幂等性:
--   - 建表使用 CREATE TABLE IF NOT EXISTS;
--   - 加列/改约束前先查 INFORMATION_SCHEMA, 重复执行安全;
--   - 默认团队仅当用户没有任何 owner 团队时创建。
-- 生产环境需在低峰期手动执行, 执行前请备份数据。
-- 注意: 本阶段不创建 alert_rules 表 (仓库当前不存在该表)。
-- ============================================================

-- 脚本包含中文注释, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

-- ============================================================
-- 1. 团队相关三张表
-- ============================================================
CREATE TABLE IF NOT EXISTS `teams` (
    `id`             BIGINT       NOT NULL AUTO_INCREMENT,
    `name`           VARCHAR(100) NOT NULL,
    `description`    TEXT,
    `owner_user_id`  BIGINT       NOT NULL,
    `plan`           VARCHAR(20)  NOT NULL DEFAULT 'free',
    `brand_config`   JSON,
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_teams_owner` (`owner_user_id`),
    CONSTRAINT `fk_teams_owner` FOREIGN KEY (`owner_user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队表';

CREATE TABLE IF NOT EXISTS `team_members` (
    `id`          BIGINT      NOT NULL AUTO_INCREMENT,
    `team_id`     BIGINT      NOT NULL,
    `user_id`     BIGINT      NOT NULL,
    `role`        VARCHAR(20) NOT NULL,
    `status`      VARCHAR(20) NOT NULL DEFAULT 'active' COMMENT 'active/invited/removed',
    `joined_at`   DATETIME    DEFAULT NULL,
    `invited_at`  DATETIME    DEFAULT NULL,
    `removed_at`  DATETIME    DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_team_members_team_user` (`team_id`, `user_id`),
    KEY `idx_team_members_user_status` (`user_id`, `status`),
    CONSTRAINT `fk_team_members_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_team_members_user` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队成员';

CREATE TABLE IF NOT EXISTS `team_invitations` (
    `id`                  BIGINT       NOT NULL AUTO_INCREMENT,
    `team_id`             BIGINT       NOT NULL,
    `email`               VARCHAR(100) NOT NULL,
    `role`                VARCHAR(20)  NOT NULL,
    `token`               VARCHAR(64)  NOT NULL,
    `invited_by_user_id`  BIGINT       NOT NULL,
    `status`              VARCHAR(20)  NOT NULL DEFAULT 'pending' COMMENT 'pending/accepted/expired/revoked',
    `expires_at`          DATETIME     NOT NULL,
    `created_at`          DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `accepted_at`         DATETIME     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_team_invitations_token` (`token`),
    KEY `idx_team_invitations_team_status` (`team_id`, `status`),
    KEY `idx_team_invitations_email` (`email`),
    CONSTRAINT `fk_team_invitations_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_team_invitations_inviter` FOREIGN KEY (`invited_by_user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='团队邀请';

-- ============================================================
-- 2. 幂等辅助存储过程
--    MySQL 8 不支持 ADD COLUMN / ADD INDEX / ADD CONSTRAINT 的 IF NOT EXISTS,
--    统一先查 INFORMATION_SCHEMA 再动态执行。
-- ============================================================
DROP PROCEDURE IF EXISTS `marketai_add_column_if_not_exists`;
DROP PROCEDURE IF EXISTS `marketai_make_column_not_null`;
DROP PROCEDURE IF EXISTS `marketai_add_index_if_not_exists`;
DROP PROCEDURE IF EXISTS `marketai_add_fk_if_not_exists`;

DELIMITER $$

CREATE PROCEDURE `marketai_add_column_if_not_exists`(
    IN p_table VARCHAR(64),
    IN p_column VARCHAR(64),
    IN p_definition VARCHAR(255)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = p_table
          AND COLUMN_NAME = p_column
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$

CREATE PROCEDURE `marketai_make_column_not_null`(
    IN p_table VARCHAR(64),
    IN p_column VARCHAR(64),
    IN p_definition VARCHAR(255)
)
BEGIN
    IF EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = p_table
          AND COLUMN_NAME = p_column
          AND IS_NULLABLE = 'YES'
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` MODIFY COLUMN `', p_column, '` ', p_definition);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$

CREATE PROCEDURE `marketai_add_index_if_not_exists`(
    IN p_table VARCHAR(64),
    IN p_index VARCHAR(64),
    IN p_columns VARCHAR(255)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME = p_table
          AND INDEX_NAME = p_index
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD INDEX `', p_index, '` (', p_columns, ')');
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$

CREATE PROCEDURE `marketai_add_fk_if_not_exists`(
    IN p_table VARCHAR(64),
    IN p_fk VARCHAR(64),
    IN p_clause VARCHAR(255)
)
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS
        WHERE CONSTRAINT_SCHEMA = DATABASE()
          AND TABLE_NAME = p_table
          AND CONSTRAINT_NAME = p_fk
          AND CONSTRAINT_TYPE = 'FOREIGN KEY'
    ) THEN
        SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD CONSTRAINT `', p_fk, '` ', p_clause);
        PREPARE stmt FROM @ddl;
        EXECUTE stmt;
        DEALLOCATE PREPARE stmt;
    END IF;
END$$

DELIMITER ;

-- ============================================================
-- 3. projects / reports 增加 nullable team_id, 便于先回填再收紧 NOT NULL
-- ============================================================
CALL `marketai_add_column_if_not_exists`('projects', 'team_id', 'BIGINT NULL COMMENT ''所属团队 ID''');
CALL `marketai_add_column_if_not_exists`('reports', 'team_id', 'BIGINT NULL COMMENT ''所属团队 ID''');

-- ============================================================
-- 4. 为每个没有 owner 团队的用户创建默认团队
--    名称取昵称(为空回退邮箱)前 90 字符 + '的团队'; plan=free, brand_config={}
-- ============================================================
INSERT INTO `teams` (`name`, `owner_user_id`, `plan`, `brand_config`)
SELECT CONCAT(LEFT(COALESCE(NULLIF(u.nickname, ''), u.email), 90), '的团队'),
       u.id,
       'free',
       JSON_OBJECT()
FROM `users` u
WHERE NOT EXISTS (
    SELECT 1 FROM `teams` t WHERE t.owner_user_id = u.id
);

-- ============================================================
-- 5. 确保每个团队的 owner 都是 admin + active 成员
-- ============================================================
INSERT INTO `team_members` (`team_id`, `user_id`, `role`, `status`, `joined_at`)
SELECT t.id, t.owner_user_id, 'admin', 'active', NOW()
FROM `teams` t
WHERE NOT EXISTS (
    SELECT 1 FROM `team_members` m
    WHERE m.team_id = t.id AND m.user_id = t.owner_user_id
);

-- ============================================================
-- 6. 回填 projects.team_id = 项目创建者最早创建的 owner 团队
--    (MIN(id) 即最早创建的团队)
-- ============================================================
UPDATE `projects` p
JOIN (
    SELECT owner_user_id, MIN(id) AS team_id
    FROM `teams`
    GROUP BY owner_user_id
) t ON t.owner_user_id = p.user_id
SET p.team_id = t.team_id
WHERE p.team_id IS NULL;

-- ============================================================
-- 7. 回填 reports.team_id = 所属项目的 team_id;
--    项目缺失时回退到报告创建者的 owner 团队
-- ============================================================
UPDATE `reports` r
LEFT JOIN `projects` p ON p.id = r.project_id
LEFT JOIN (
    SELECT owner_user_id, MIN(id) AS team_id
    FROM `teams`
    GROUP BY owner_user_id
) t ON t.owner_user_id = r.user_id
SET r.team_id = COALESCE(p.team_id, t.team_id)
WHERE r.team_id IS NULL;

-- ============================================================
-- 8. 收紧 team_id 为 NOT NULL
-- ============================================================
CALL `marketai_make_column_not_null`('projects', 'team_id', 'BIGINT NOT NULL COMMENT ''所属团队 ID''');
CALL `marketai_make_column_not_null`('reports', 'team_id', 'BIGINT NOT NULL COMMENT ''所属团队 ID''');

-- ============================================================
-- 9. 索引与外键
-- ============================================================
CALL `marketai_add_index_if_not_exists`('projects', 'idx_projects_team', '`team_id`');
CALL `marketai_add_index_if_not_exists`('reports', 'idx_reports_team', '`team_id`');

CALL `marketai_add_fk_if_not_exists`(
    'projects', 'fk_projects_team_id',
    'FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE'
);
CALL `marketai_add_fk_if_not_exists`(
    'reports', 'fk_reports_team_id',
    'FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE'
);

-- ============================================================
-- 10. 清理辅助存储过程
-- ============================================================
DROP PROCEDURE IF EXISTS `marketai_add_column_if_not_exists`;
DROP PROCEDURE IF EXISTS `marketai_make_column_not_null`;
DROP PROCEDURE IF EXISTS `marketai_add_index_if_not_exists`;
DROP PROCEDURE IF EXISTS `marketai_add_fk_if_not_exists`;

-- ============================================================
-- 11. 人工校验 (只读, 不删除数据): 应返回 0 行
-- ============================================================
-- SELECT p.id FROM projects p LEFT JOIN teams t ON t.id = p.team_id WHERE t.id IS NULL;
-- SELECT r.id FROM reports r LEFT JOIN teams t ON t.id = r.team_id WHERE t.id IS NULL;
