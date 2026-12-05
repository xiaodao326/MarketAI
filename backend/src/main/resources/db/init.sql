-- ============================================================
-- MarketAI Phase 1 数据库初始化脚本
-- 版本: 1.0.0
-- 创建时间: 2026-05-11
-- 数据库: MySQL 8.0, 字符集 utf8mb4
-- ============================================================

-- 确保使用目标数据库
-- USE marketai;

-- ============================================================
-- 1. 用户表
-- 核心实体,存储注册用户信息,BCrypt 加密存储密码
-- ============================================================
CREATE TABLE IF NOT EXISTS `users` (
    `id`            BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '用户主键',
    `email`         VARCHAR(100)    NOT NULL                 COMMENT '登录邮箱(唯一)',
    `password_hash` VARCHAR(255)    NOT NULL                 COMMENT 'BCrypt 加密后的密码',
    `nickname`      VARCHAR(50)     NOT NULL                 COMMENT '用户昵称',
    `avatar_url`    VARCHAR(500)    DEFAULT NULL             COMMENT '头像 URL',
    `status`        TINYINT         NOT NULL DEFAULT 1       COMMENT '账户状态: 0=禁用, 1=正常',
    `created_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
    `updated_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_email` (`email`),
    KEY `idx_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- ============================================================
-- 1.1 团队表
-- 每个用户迁移/注册时至少拥有一个团队, 团队是项目与报告的归属单元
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

-- ============================================================
-- 1.2 团队成员表
-- 记录用户在团队内的角色与状态, (team_id, user_id) 唯一
-- ============================================================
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

-- ============================================================
-- 1.3 团队邀请表
-- 通过唯一 token 邀请邮箱加入团队, 7 天过期
-- ============================================================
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
-- 2. 分析项目表
-- 用户可创建多个分析项目,每个项目独立配置行业、关键词、竞品等信息
-- ============================================================
CREATE TABLE IF NOT EXISTS `projects` (
    `id`            BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '项目主键',
    `user_id`       BIGINT          NOT NULL                 COMMENT '创建者用户 ID',
    `team_id`       BIGINT          NOT NULL                 COMMENT '所属团队 ID',
    `name`          VARCHAR(100)    NOT NULL                 COMMENT '项目名称',
    `description`   TEXT                                     COMMENT '项目描述',
    `industry`      VARCHAR(50)     NOT NULL                 COMMENT '行业标签, 如: 电商/SaaS/金融/教育',
    `target_market` VARCHAR(50)     NOT NULL                 COMMENT '目标市场区域, 如: 中国/北美/东南亚',
    `keywords`      JSON                                     COMMENT '监控关键词数组, 如: ["智能客服","AI客服"]',
    `competitors`   JSON                                     COMMENT '竞品名单数组, 如: ["Zendesk","Intercom"]',
    `competitor_apps` JSON NULL                              COMMENT '竞品 app 映射: [{"name":"微信","appId":"414478124"}]',
    `status`        TINYINT         NOT NULL DEFAULT 0       COMMENT '项目状态: 0=草稿, 1=活跃, 2=归档',
    `created_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_projects_team` (`team_id`),
    KEY `idx_status` (`status`),
    KEY `idx_industry` (`industry`),
    CONSTRAINT `fk_projects_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_projects_team_id` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='分析项目表';

-- ============================================================
-- 2.1 数据源配置表
-- 全局数据源配置, 应用启动时由 DataSourceRegistry 按配置补齐缺失行
-- ============================================================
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

-- ============================================================
-- 3. 市场趋势时序数据表
-- 存储各数据源的市场趋势指标,按日期粒度记录,支持多维度查询
-- ============================================================
CREATE TABLE IF NOT EXISTS `trend_data` (
    `id`            BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '数据主键',
    `project_id`    BIGINT          NOT NULL                 COMMENT '所属项目 ID',
    `keyword`       VARCHAR(100)    NOT NULL                 COMMENT '监控关键词',
    `source`        VARCHAR(20)     NOT NULL                 COMMENT '数据源: google_trends/baidu_index/weibo',
    `metric_type`   VARCHAR(20)     NOT NULL                 COMMENT '指标类型: search_volume/social_mentions/sentiment_score',
    `value`         DECIMAL(15,2)   NOT NULL                 COMMENT '指标数值',
    `data_date`     DATE            NOT NULL                 COMMENT '数据日期',
    `source_id`     BIGINT          DEFAULT NULL             COMMENT '数据源 ID, 关联 data_sources.id',
    `raw_data`      JSON                                     COMMENT '原始数据备份',
    `confidence`    DECIMAL(3,2)    DEFAULT NULL             COMMENT '数据可信度 0-1',
    `created_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '入库时间',
    PRIMARY KEY (`id`),
    KEY `idx_project_keyword_date` (`project_id`, `keyword`, `data_date`),
    KEY `idx_source_date` (`source`, `data_date`),
    KEY `idx_metric_type` (`metric_type`),
    CONSTRAINT `fk_trend_data_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_trend_data_source_id` FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='市场趋势时序数据表';

-- 防止重复采集: (项目, 关键词, 数据源, 指标类型, 日期) 五元组唯一
-- 配合 INSERT IGNORE 实现幂等写入
-- 注意: MySQL 8 不支持 CREATE INDEX IF NOT EXISTS, 改用 ALTER TABLE ADD KEY。
-- 已存在同名索引时重复执行会报 "Duplicate key name", 由
-- spring.sql.init.continue-on-error: true 容忍, 不影响启动。
-- 建唯一索引前先清理重复行, 否则旧库 (从未有过 uk_trend_data) 会因 1062 失败。
-- 唯一索引使用 keyword(50) 前缀, 因此按 LEFT(keyword, 50) 判重;
-- 每组重复保留 id 最小的一行, 与旧版 INSERT IGNORE 保留首条的行为一致。
DELETE t1 FROM `trend_data` t1
JOIN `trend_data` t2
  ON t1.id > t2.id
 AND t1.project_id = t2.project_id
 AND LEFT(t1.keyword, 50) = LEFT(t2.keyword, 50)
 AND t1.source = t2.source
 AND t1.metric_type = t2.metric_type
 AND t1.data_date = t2.data_date;

ALTER TABLE `trend_data` ADD UNIQUE KEY `uk_trend_data`
    (`project_id`, `keyword`(50), `source`, `metric_type`, `data_date`);

-- 仪表盘聚合查询优化索引: sumValue / selectKeywordRanking 走 project_id+source+metric_type+data_date 前缀
-- EXPLAIN 验证: type=range, key=idx_trend_project_source_metric_date, 无全表扫描
ALTER TABLE `trend_data` ADD KEY `idx_trend_project_source_metric_date`
    (`project_id`, `source`, `metric_type`, `data_date`);

-- ============================================================
-- 3.1 用户级数据源配置表
-- 用户对单个数据源的开关与自定义参数, 无记录时回退全局配置
-- ============================================================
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

-- ============================================================
-- 3.2 数据同步日志表
-- 每次同步结束写入一条记录, 项目级同步带 project_id, 全量同步为 NULL
-- ============================================================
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

-- ============================================================
-- 4. AI 需求洞察报告表
-- 存储 AI 模型生成的市场分析报告,包含多维度评分、痛点、机会、风险及行动建议
-- ============================================================
CREATE TABLE IF NOT EXISTS `insight_reports` (
    `id`                BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '报告主键',
    `project_id`        BIGINT          NOT NULL                 COMMENT '所属项目 ID',
    `title`             VARCHAR(200)    NOT NULL                 COMMENT '报告标题',
    `status`            VARCHAR(20)     NOT NULL DEFAULT 'pending' COMMENT '报告状态: pending/processing/completed/failed',
    `market_fit_score`  INT             DEFAULT NULL             COMMENT '市场需求匹配度评分 0-100',
    `dimensions`        JSON                                     COMMENT '维度评分: {demand_strength, competition_saturation, growth_potential, entry_barrier}',
    `pain_points`       JSON                                     COMMENT '痛点列表, 如: [{"title":"...","severity":"high","desc":"..."}]',
    `opportunities`     JSON                                     COMMENT '机会矩阵, 如: [{"area":"...","potential":85,"effort":60}]',
    `risks`             JSON                                     COMMENT '风险评估, 如: [{"risk":"...","probability":"high","impact":"medium","mitigation":"..."}]',
    `actions`           JSON                                     COMMENT '行动建议, 如: [{"priority":1,"action":"...","timeline":"短期","effort":"低"}]',
    `ai_model`          VARCHAR(50)     DEFAULT NULL             COMMENT '使用的 AI 模型: deepseek/qwen/glm',
    `tokens_used`       INT             DEFAULT 0                COMMENT '消耗的 token 数',
    `error_message`     TEXT            DEFAULT NULL             COMMENT '失败时的错误信息',
    `created_at`        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    `completed_at`      DATETIME        DEFAULT NULL             COMMENT '报告生成完成时间',
    PRIMARY KEY (`id`),
    KEY `idx_project_id` (`project_id`),
    KEY `idx_status` (`status`),
    KEY `idx_ai_model` (`ai_model`),
    CONSTRAINT `fk_insight_reports_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 需求洞察报告表';

-- ============================================================
-- 5. 用户画像表
-- 基于 AI 分析生成的目标用户画像,包含决策参数和行为特征
-- ============================================================
CREATE TABLE IF NOT EXISTS `personas` (
    `id`                BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '画像主键',
    `project_id`        BIGINT          NOT NULL                 COMMENT '所属项目 ID',
    `name`              VARCHAR(50)     NOT NULL                 COMMENT '画像姓名/代号',
    `role`              VARCHAR(100)    NOT NULL                 COMMENT '职位/身份描述',
    `age_range`         VARCHAR(20)     NOT NULL                 COMMENT '年龄区间, 如: 25-35',
    `market_share`      DECIMAL(5,2)    NOT NULL DEFAULT 0.00    COMMENT '该画像在市场中的占比百分比',
    `is_primary`        TINYINT(1)      NOT NULL DEFAULT 0       COMMENT '是否核心用户: 0=否, 1=是',
    `goals`             JSON                                     COMMENT '核心目标标签数组, 如: ["提升效率","降低成本"]',
    `pain_points`       JSON                                     COMMENT '痛点列表, 如: [{"point":"...","severity":"high"}]',
    `quote`             TEXT                                     COMMENT '代表性用户引言',
    `decision_params`   JSON                                     COMMENT '决策参数: {payment_willingness, decision_cycle, budget_range, tech_capability}',
    `created_at`        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_project_id` (`project_id`),
    KEY `idx_is_primary` (`is_primary`),
    CONSTRAINT `fk_personas_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户画像表';

-- ============================================================
-- 6. 竞品信息表
-- 存储竞品详细分析数据,包括功能矩阵、用户评分、融资阶段、威胁等级等
-- ============================================================
CREATE TABLE IF NOT EXISTS `competitors` (
    `id`            BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '竞品主键',
    `project_id`    BIGINT          NOT NULL                 COMMENT '所属项目 ID',
    `name`          VARCHAR(100)    NOT NULL                 COMMENT '竞品名称',
    `logo_url`      VARCHAR(500)    DEFAULT NULL             COMMENT '竞品 logo URL',
    `website`       VARCHAR(500)    DEFAULT NULL             COMMENT '竞品官网地址',
    `type`          VARCHAR(50)     NOT NULL                 COMMENT '竞品类型: direct/indirect/potential',
    `region`        VARCHAR(50)     NOT NULL                 COMMENT '竞品所在区域/国家',
    `rating`        DECIMAL(3,2)    NOT NULL DEFAULT 0.00    COMMENT '用户综合评分 0.00-5.00',
    `mau`           INT             DEFAULT NULL             COMMENT '月活跃用户数(估算)',
    `pricing_model` VARCHAR(200)    DEFAULT NULL             COMMENT '定价模式描述, 如: 订阅制/按量付费/免费增值',
    `funding_stage` VARCHAR(50)     DEFAULT NULL             COMMENT '融资阶段, 如: 种子轮/A轮/已上市',
    `threat_level`  VARCHAR(20)     NOT NULL DEFAULT 'medium' COMMENT '威胁等级: high/medium/low',
    `features`      JSON                                     COMMENT '功能支持矩阵: {"feature_name":"yes"|"partial"|"no"}',
    `reviews`       JSON                                     COMMENT '用户评论摘要数组',
    `strengths`     JSON                                     COMMENT 'AI 总结的优势列表',
    `weaknesses`    JSON                                     COMMENT 'AI 总结的劣势列表',
    `needs_user_input` TINYINT(1)  NOT NULL DEFAULT 0       COMMENT 'AI 不熟悉该竞品时为 1, 提示用户补充',
    `created_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    KEY `idx_project_id` (`project_id`),
    KEY `idx_type` (`type`),
    KEY `idx_threat_level` (`threat_level`),
    CONSTRAINT `fk_competitors_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='竞品信息表';

-- ============================================================
-- 6.1 竞品对比分析报告表 (项目级聚合数据)
-- 每个项目一行, 存储项目级矩阵特征列表、空白机会标记、AI 差异化建议
-- 单个竞品的支持度仍存在 competitors.features 中, 此表只放跨竞品的聚合视图
-- ============================================================
CREATE TABLE IF NOT EXISTS `competitor_reports` (
    `id`                       BIGINT      NOT NULL AUTO_INCREMENT COMMENT '报告主键',
    `project_id`               BIGINT      NOT NULL                COMMENT '所属项目 ID',
    `feature_matrix`           JSON                                COMMENT '{features:[...], opportunities:[...]}',
    `differentiation_insights` JSON                                COMMENT '差异化建议数组',
    `ai_model`                 VARCHAR(50) DEFAULT NULL            COMMENT '使用的 AI 模型',
    `tokens_used`              INT         DEFAULT 0               COMMENT '消耗的 token 数',
    `created_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`               DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_project_id` (`project_id`),
    CONSTRAINT `fk_competitor_reports_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='竞品对比分析报告表(项目级)';

-- ============================================================
-- 7. 异步分析任务表
-- 追踪 AI 分析任务的执行状态,result_id 多态关联到具体产出表
-- result_id 可能是 insight_reports/personas/competitors 中某张表的 ID,
-- 由 task_type 字段指明目标表,因此不建立外键约束
-- ============================================================
CREATE TABLE IF NOT EXISTS `analysis_tasks` (
    `id`                BIGINT          NOT NULL AUTO_INCREMENT  COMMENT '任务主键',
    `user_id`           BIGINT          NOT NULL                 COMMENT '发起任务的用户 ID',
    `project_id`        BIGINT          NOT NULL                 COMMENT '所属项目 ID',
    `task_type`         VARCHAR(50)     NOT NULL                 COMMENT '任务类型: insight/persona/competitor',
    `status`            VARCHAR(20)     NOT NULL DEFAULT 'pending' COMMENT '任务状态: pending/running/completed/failed',
    `progress`          INT             NOT NULL DEFAULT 0       COMMENT '任务进度 0-100',
    `result_id`         BIGINT          DEFAULT NULL             COMMENT '关联产出表(insight_reports/personas/competitors)的主键 ID',
    `input_params`      JSON            NOT NULL                 COMMENT '任务输入参数, 如: {"keywords":["AI客服"],"competitors":["Zendesk"]}',
    `error_message`     TEXT            DEFAULT NULL             COMMENT '失败时的错误信息',
    `started_at`        DATETIME        DEFAULT NULL             COMMENT '任务开始执行时间',
    `completed_at`      DATETIME        DEFAULT NULL             COMMENT '任务完成时间',
    `created_at`        DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '任务创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_project_id` (`project_id`),
    KEY `idx_task_type_status` (`task_type`, `status`),
    KEY `idx_status` (`status`),
    CONSTRAINT `fk_analysis_tasks_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_analysis_tasks_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='异步分析任务表';

-- ============================================================
-- 8. 报告系统
-- ============================================================
CREATE TABLE IF NOT EXISTS `reports` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '报告主键',
    `user_id`          BIGINT       NOT NULL COMMENT '报告创建者',
    `team_id`          BIGINT       NOT NULL COMMENT '所属团队 ID',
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
    KEY `idx_reports_team` (`team_id`),
    KEY `idx_reports_project` (`project_id`),
    KEY `idx_reports_status` (`status`),
    CONSTRAINT `fk_reports_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_reports_team_id` FOREIGN KEY (`team_id`) REFERENCES `teams`(`id`) ON DELETE CASCADE,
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

-- ============================================================
-- 9. 报告导出与分享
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

-- ============================================================
-- 10. 团队看板
-- board_tasks 按 team_id + project_id 归属; board_comments 支持 Markdown 与 @提及
-- activity_logs 记录看板写操作, 由 Spring 事件异步写入
-- ============================================================
CREATE TABLE IF NOT EXISTS `board_tasks` (
    `id`                    BIGINT       NOT NULL AUTO_INCREMENT COMMENT '任务主键',
    `team_id`               BIGINT       NOT NULL COMMENT '所属团队 ID',
    `project_id`            BIGINT       NOT NULL COMMENT '所属项目 ID',
    `parent_task_id`        BIGINT       DEFAULT NULL COMMENT '父任务 ID, 仅允许一层父子关系',
    `title`                 VARCHAR(200) NOT NULL COMMENT '任务标题',
    `description`           TEXT         COMMENT '任务描述, 前端 TipTap 输出的 HTML',
    `status`                VARCHAR(20)  NOT NULL DEFAULT 'todo' COMMENT 'todo/in_progress/review/done',
    `category`              VARCHAR(30)  NOT NULL DEFAULT 'research' COMMENT 'research/competitor/persona/strategy/report/tech/custom',
    `priority`              VARCHAR(20)  NOT NULL DEFAULT 'normal' COMMENT 'low/normal/high/urgent',
    `assignee_id`           BIGINT       DEFAULT NULL COMMENT '负责人用户 ID',
    `created_by_user_id`    BIGINT       NOT NULL COMMENT '创建者用户 ID',
    `due_date`              DATE         DEFAULT NULL COMMENT '截止日期',
    `position`              INT          NOT NULL DEFAULT 0 COMMENT '同项目同状态内排序值, 升序',
    `ai_assisted`           TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否由 AI 辅助生成',
    `related_report_id`     BIGINT       DEFAULT NULL COMMENT '关联报告 ID',
    `related_persona_id`    BIGINT       DEFAULT NULL COMMENT '关联用户画像 ID',
    `related_competitor_id` BIGINT       DEFAULT NULL COMMENT '关联竞品 ID',
    `completed_at`          DATETIME     DEFAULT NULL COMMENT '完成时间, status=done 时写入',
    `created_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`            DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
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

-- ============================================================
-- 11. 报告内联批注
-- annotations 锚定 report block 内的文本区间;
-- annotation_comments 支持 Markdown 评论、@提及与 AI 建议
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

-- ============================================================
-- NewsNow 热榜聚合数据源
-- 需配合 docker compose 中的 newsnow sidecar；base_url 可按环境覆盖。
-- ============================================================
INSERT INTO `data_sources`
    (`code`, `name`, `category`, `enabled`, `sync_interval_hours`, `config`, `status`)
SELECT 'newsnow', '热榜聚合', 'social', 1, 1,
       JSON_OBJECT('base_url', 'http://localhost:4444',
                   'platforms', 'weibo,zhihu,baidu'),
       'warning'
WHERE NOT EXISTS (SELECT 1 FROM `data_sources` WHERE `code` = 'newsnow');
