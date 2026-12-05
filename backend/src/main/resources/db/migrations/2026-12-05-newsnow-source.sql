-- ============================================================
-- 增量迁移: NewsNow 热榜聚合数据源 (2026-12-05)
--
-- 依赖: NewsNow sidecar 运行在 backend 可访问的地址，
--       默认 http://localhost:4444，生产 compose 为 http://newsnow:4444。
--       可用环境变量 MARKETAI_NEWSNOW_BASE_URL 覆盖 config.base_url。
--
-- 使用方式:
--   mysql --default-character-set=utf8mb4 -u root -p marketai \
--     < migrations/2026-12-05-newsnow-source.sql
--
-- 幂等性: 已存在 code=newsnow 时不重复插入。
-- ============================================================

SET NAMES utf8mb4;

INSERT INTO `data_sources`
    (`code`, `name`, `category`, `enabled`, `sync_interval_hours`, `config`, `status`)
SELECT 'newsnow', '热榜聚合', 'social', 1, 1,
       JSON_OBJECT('base_url', 'http://localhost:4444',
                   'platforms', 'weibo,zhihu,baidu'),
       'warning'
WHERE NOT EXISTS (SELECT 1 FROM `data_sources` WHERE `code` = 'newsnow');
