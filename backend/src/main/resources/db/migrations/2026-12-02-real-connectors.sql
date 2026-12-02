-- ============================================================
-- 增量迁移: 真实数据源连接器 (2026-12-02)
-- 1. projects 增加 competitor_apps, 存储竞品 app 映射
-- 2. 将 weibo 的 config.base_url 从旧 GitHub 快照地址修正为 origin
--
-- 使用方式:
--   mysql -u root -p marketai < migrations/2026-12-02-real-connectors.sql
--
-- 幂等性: 新列通过存储过程检测; base_url 仅在仍等于旧种子值时更新,
-- 重复执行不会报错, 也不会覆盖管理员自定义配置
-- ============================================================

-- 列注释包含中文, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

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

CALL add_column_if_not_exists('projects', 'competitor_apps',
    'JSON NULL COMMENT ''竞品 app 映射: [{"name":"微信","appId":"414478124"}]''');

DROP PROCEDURE IF EXISTS `add_column_if_not_exists`;

-- ---- 修正 weibo base_url (旧种子值为 GitHub 快照目录) --------------
-- base_url 统一为 origin; 连接器自行追加固定接口路径
UPDATE data_sources
   SET config = JSON_SET(COALESCE(config, JSON_OBJECT()), '$.base_url', 'https://weibo.com')
 WHERE code = 'weibo'
   AND JSON_UNQUOTE(JSON_EXTRACT(config, '$.base_url'))
       = 'https://raw.githubusercontent.com/justjavac/weibo-trending-hot-search/master/raw/';
