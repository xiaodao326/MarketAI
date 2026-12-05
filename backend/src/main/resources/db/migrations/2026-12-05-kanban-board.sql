-- ============================================================
-- 增量迁移: 团队看板 (2026-12-05)
-- 1. 新增 board_tasks (看板任务) / board_comments (任务评论) / activity_logs (活动流) 三张表
-- 2. 任务按 team_id + project_id 归属; 支持父子任务、负责人、关联报告/画像/竞品
-- 3. 活动流由看板写操作异步写入, 结构支持后续扩展 entity_type
--
-- 使用方式:
--   mysql --default-character-set=utf8mb4 -u root -p marketai < migrations/2026-12-05-kanban-board.sql
--
-- 幂等性:
--   三张表均使用 CREATE TABLE IF NOT EXISTS, 重复执行安全。
-- 生产环境需在低峰期手动执行, 执行前请备份数据。
-- ============================================================

-- 脚本包含中文注释, 显式指定连接字符集, 避免部分 mysql 客户端默认编码导致 1366
SET NAMES utf8mb4;

-- ============================================================
-- 1. 看板任务表
-- 同项目同状态内按 position 升序; position 采用 1000 步长, 不足时由服务层重排
-- ============================================================
CREATE TABLE IF NOT EXISTS `board_tasks` (
    `id`                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '任务主键',
    `team_id`              BIGINT       NOT NULL COMMENT '所属团队 ID',
    `project_id`           BIGINT       NOT NULL COMMENT '所属项目 ID',
    `parent_task_id`       BIGINT       DEFAULT NULL COMMENT '父任务 ID, 仅允许一层父子关系',
    `title`                VARCHAR(200) NOT NULL COMMENT '任务标题',
    `description`          TEXT         COMMENT '任务描述, 前端 TipTap 输出的 HTML',
    `status`               VARCHAR(20)  NOT NULL DEFAULT 'todo' COMMENT 'todo/in_progress/review/done',
    `category`             VARCHAR(30)  NOT NULL DEFAULT 'research' COMMENT 'research/competitor/persona/strategy/report/tech/custom',
    `priority`             VARCHAR(20)  NOT NULL DEFAULT 'normal' COMMENT 'low/normal/high/urgent',
    `assignee_id`          BIGINT       DEFAULT NULL COMMENT '负责人用户 ID',
    `created_by_user_id`   BIGINT       NOT NULL COMMENT '创建者用户 ID',
    `due_date`             DATE         DEFAULT NULL COMMENT '截止日期',
    `position`             INT          NOT NULL DEFAULT 0 COMMENT '同项目同状态内排序值, 升序',
    `ai_assisted`          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否由 AI 辅助生成',
    `related_report_id`    BIGINT       DEFAULT NULL COMMENT '关联报告 ID',
    `related_persona_id`   BIGINT       DEFAULT NULL COMMENT '关联用户画像 ID',
    `related_competitor_id` BIGINT      DEFAULT NULL COMMENT '关联竞品 ID',
    `completed_at`         DATETIME     DEFAULT NULL COMMENT '完成时间, status=done 时写入',
    `created_at`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_board_tasks_project_status_position` (`project_id`, `status`, `position`),
    KEY `idx_board_tasks_team_status` (`team_id`, `status`),
    KEY `idx_board_tasks_assignee` (`assignee_id`),
    KEY `idx_board_tasks_parent` (`parent_task_id`),
    KEY `idx_board_tasks_related_report` (`related_report_id`),
    CONSTRAINT `fk_board_tasks_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_board_tasks_project` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_board_tasks_parent` FOREIGN KEY (`parent_task_id`) REFERENCES `board_tasks`(`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_board_tasks_assignee` FOREIGN KEY (`assignee_id`) REFERENCES `users`(`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_board_tasks_created_by` FOREIGN KEY (`created_by_user_id`) REFERENCES `users`(`id`) ON DELETE RESTRICT,
    CONSTRAINT `fk_board_tasks_related_report` FOREIGN KEY (`related_report_id`) REFERENCES `reports`(`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_board_tasks_related_persona` FOREIGN KEY (`related_persona_id`) REFERENCES `personas`(`id`) ON DELETE SET NULL,
    CONSTRAINT `fk_board_tasks_related_competitor` FOREIGN KEY (`related_competitor_id`) REFERENCES `competitors`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='看板任务表';

-- ============================================================
-- 2. 看板任务评论表
-- content 保存 Markdown 原文; mentioned_users 为用户 ID 数组
-- ============================================================
CREATE TABLE IF NOT EXISTS `board_comments` (
    `id`              BIGINT      NOT NULL AUTO_INCREMENT COMMENT '评论主键',
    `task_id`         BIGINT      NOT NULL COMMENT '所属任务 ID',
    `user_id`         BIGINT      NOT NULL COMMENT '评论者用户 ID',
    `content`         TEXT        NOT NULL COMMENT '评论内容, Markdown 原文',
    `mentioned_users` JSON        DEFAULT NULL COMMENT '被提及的用户 ID 数组',
    `created_at`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_board_comments_task_created` (`task_id`, `created_at`),
    CONSTRAINT `fk_board_comments_task` FOREIGN KEY (`task_id`) REFERENCES `board_tasks`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_board_comments_user` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='看板任务评论表';

-- ============================================================
-- 3. 活动流表
-- user_id 为 NULL 时表示系统/AI 活动; metadata 保存变更详情
-- ============================================================
CREATE TABLE IF NOT EXISTS `activity_logs` (
    `id`           BIGINT      NOT NULL AUTO_INCREMENT COMMENT '活动日志主键',
    `team_id`      BIGINT      NOT NULL COMMENT '所属团队 ID',
    `user_id`      BIGINT      DEFAULT NULL COMMENT '操作用户 ID, 系统活动为 NULL',
    `actor_type`   VARCHAR(20) NOT NULL COMMENT 'user/ai/system',
    `action`       VARCHAR(50) NOT NULL COMMENT 'created/updated/moved/commented/completed/assigned/deleted/mentioned',
    `entity_type`  VARCHAR(50) NOT NULL COMMENT '实体类型, 本阶段为 task',
    `entity_id`    BIGINT      NOT NULL COMMENT '实体 ID',
    `metadata`     JSON        DEFAULT NULL COMMENT '活动详情, 如旧状态/新状态、负责人、标题',
    `created_at`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_activity_logs_team_created` (`team_id`, `created_at`),
    KEY `idx_activity_logs_entity` (`entity_type`, `entity_id`),
    CONSTRAINT `fk_activity_logs_team` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_activity_logs_user` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='活动流表';
