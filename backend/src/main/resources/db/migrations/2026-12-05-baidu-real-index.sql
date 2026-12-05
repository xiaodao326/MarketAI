-- ============================================================
-- 增量迁移: 关闭百度指数模拟数据 (2026-12-05)
--
-- BaiduIndexConnector 已改为真实接口，必须先由用户在数据源配置中提交
-- BDUSS Cookie 与 Cipher-Text；没有凭据时返回空结果，不再生成 Mock。
--
-- 本脚本删除历史模拟数据：旧 Mock 数据满足 confidence=0.60 且 raw_data 为空。
-- 真实百度指数数据的 confidence=0.95，不会被误删。
--
-- 幂等性: DELETE 可重复执行。
-- ============================================================

SET NAMES utf8mb4;

DELETE FROM `trend_data`
WHERE `source` = 'baidu_index'
  AND (`confidence` IS NULL OR `confidence` = 0.60)
  AND `raw_data` IS NULL;

UPDATE `data_sources`
SET `config` = JSON_SET(COALESCE(`config`, JSON_OBJECT()), '$.rate_limit_per_minute', 10)
WHERE `code` = 'baidu_index';
