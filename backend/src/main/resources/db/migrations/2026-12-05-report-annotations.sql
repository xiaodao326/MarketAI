-- ============================================================
-- 增量迁移: 报告内联批注 (2026-12-05)
-- 1. 新增 annotations 报告批注表 (锚定 report block 内文本区间)
-- 2. 新增 annotation_comments 批注评论表 (Markdown + @提及 + AI 建议)
--
-- 使用方式:
--   mysql --default-character-set=utf8mb4 -u root -p marketai < migrations/2026-12-05-report-annotations.sql
--
-- 幂等性:
--   两张表均使用 CREATE TABLE IF NOT EXISTS, 重复执行安全。
-- 生产环境需在低峰期手动执行, 执行前请备份数据。
-- ============================================================

-- 脚本包含中文注释, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

-- ============================================================
-- 1. 报告批注表
-- selection 存 {startOffset,endOffset,text,prefix,suffix},
-- 报告内容变化后依靠文本指纹与前后上下文重新定位。
-- ============================================================
CREATE TABLE IF NOT EXISTS `annotations` (
    `id`                  BIGINT      NOT NULL AUTO_INCREMENT COMMENT '批注主键',
    `report_id`           BIGINT      NOT NULL COMMENT '所属报告 ID',
    `user_id`             BIGINT      NOT NULL COMMENT '创建者用户 ID',
    `block_id`            VARCHAR(50) NOT NULL COMMENT '报告 blocks 中的 block.id',
    `selection`           JSON        NOT NULL COMMENT '选区: {startOffset,endOffset,text,prefix,suffix}',
    `highlight_type`      VARCHAR(20) NOT NULL DEFAULT 'discussion' COMMENT 'discussion/info',
    `status`              VARCHAR(20) NOT NULL DEFAULT 'open' COMMENT 'open/resolved/converted_to_task',
    `resolved_by_user_id` BIGINT      DEFAULT NULL COMMENT '解决/转任务操作者用户 ID',
    `created_at`          DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`          DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `resolved_at`         DATETIME    DEFAULT NULL COMMENT '解决/转任务时间',
    PRIMARY KEY (`id`),
    KEY `idx_annotations_report_status` (`report_id`, `status`),
    KEY `idx_annotations_report_block` (`report_id`, `block_id`),
    KEY `idx_annotations_user` (`user_id`),
    CONSTRAINT `fk_annotations_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_annotations_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE RESTRICT,
    CONSTRAINT `fk_annotations_resolved_by` FOREIGN KEY (`resolved_by_user_id`) REFERENCES `users`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告批注表';

-- ============================================================
-- 2. 批注评论表
-- content 保留 Markdown 原文; mentioned_users 存解析出的用户 ID 数组;
-- is_ai_generated=1 表示 AI 共识/建议评论。
-- ============================================================
CREATE TABLE IF NOT EXISTS `annotation_comments` (
    `id`              BIGINT     NOT NULL AUTO_INCREMENT COMMENT '评论主键',
    `annotation_id`   BIGINT     NOT NULL COMMENT '所属批注 ID',
    `user_id`         BIGINT     NOT NULL COMMENT '评论者用户 ID',
    `content`         TEXT       NOT NULL COMMENT '评论内容, Markdown 原文',
    `mentioned_users` JSON       DEFAULT NULL COMMENT '被提及的用户 ID 数组',
    `is_ai_generated` TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否由 AI 生成, 1=AI 建议',
    `created_at`      DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_annotation_comments_annotation_created` (`annotation_id`, `created_at`),
    CONSTRAINT `fk_annotation_comments_annotation_id` FOREIGN KEY (`annotation_id`) REFERENCES `annotations`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_annotation_comments_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='批注评论表';
