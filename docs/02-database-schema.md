# 02 — 数据库 Schema 设计

> 状态: Phase 1 骨架 + Phase 2 多数据源 + Phase 3 报告/导出/分享 + 团队协作 | 最后更新: 2026-12-04

## ER 图

```mermaid
erDiagram
    users ||--o{ teams : owns
    users ||--o{ team_members : joins
    teams ||--o{ team_members : has
    teams ||--o{ team_invitations : invites
    teams ||--o{ projects : contains
    teams ||--o{ reports : contains
    users ||--o{ projects : creates
    users ||--o{ analysis_tasks : triggers
    projects ||--o{ trend_data : has
    projects ||--o{ insight_reports : generates
    projects ||--o{ personas : has
    projects ||--o{ competitors : has
    projects ||--o{ competitor_reports : has
    projects ||--o{ analysis_tasks : belongs_to
    users ||--o{ data_source_user_config : configures
    data_sources ||--o{ data_source_user_config : has
    data_sources ||--o{ data_sync_logs : logs
    projects ||--o{ data_sync_logs : logs
    data_sources ||--o{ trend_data : sources
    users ||--o{ reports : owns
    projects ||--o{ reports : has
    reports ||--o{ report_versions : versions
    reports ||--o{ report_schedules : schedules
    users ||--o{ report_export_tasks : owns
    reports ||--o{ report_export_tasks : exports
    reports ||--o{ report_share_access_logs : logs

    users {
        bigint id PK
        varchar email UK
        varchar password_hash
        varchar nickname
        varchar avatar_url
        tinyint status
        datetime created_at
        datetime updated_at
    }

    teams {
        bigint id PK
        varchar name
        text description
        bigint owner_user_id FK
        varchar plan
        json brand_config
        datetime created_at
        datetime updated_at
    }

    team_members {
        bigint id PK
        bigint team_id FK
        bigint user_id FK
        varchar role
        varchar status
        datetime joined_at
        datetime invited_at
        datetime removed_at
    }

    team_invitations {
        bigint id PK
        bigint team_id FK
        varchar email
        varchar role
        varchar token UK
        bigint invited_by_user_id FK
        varchar status
        datetime expires_at
        datetime created_at
        datetime accepted_at
    }

    projects {
        bigint id PK
        bigint user_id FK
        bigint team_id FK
        varchar name
        text description
        varchar industry
        varchar target_market
        json keywords
        json competitors
        json competitor_apps
        tinyint status
        datetime created_at
        datetime updated_at
    }

    trend_data {
        bigint id PK
        bigint project_id FK
        varchar keyword
        varchar source
        varchar metric_type
        decimal value
        date data_date
        bigint source_id FK
        json raw_data
        decimal confidence
        datetime created_at
    }

    data_sources {
        bigint id PK
        varchar code UK
        varchar name
        varchar category
        tinyint enabled
        int sync_interval_hours
        json config
        varchar status
        datetime last_health_check_at
        datetime last_sync_at
    }

    data_source_user_config {
        bigint id PK
        bigint user_id FK
        bigint source_id FK
        tinyint enabled
        json custom_config
    }

    data_sync_logs {
        bigint id PK
        bigint source_id FK
        bigint project_id FK
        varchar sync_type
        varchar status
        int records_count
        text error_message
        int duration_ms
        datetime started_at
        datetime completed_at
    }

    insight_reports {
        bigint id PK
        bigint project_id FK
        varchar title
        varchar status
        int market_fit_score
        json dimensions
        json pain_points
        json opportunities
        json risks
        json actions
        varchar ai_model
        int tokens_used
        datetime completed_at
    }

    personas {
        bigint id PK
        bigint project_id FK
        varchar name
        varchar role
        varchar age_range
        decimal market_share
        boolean is_primary
        json goals
        json pain_points
        json decision_params
    }

    competitors {
        bigint id PK
        bigint project_id FK
        varchar name
        varchar type
        varchar region
        decimal rating
        int mau
        varchar pricing_model
        varchar funding_stage
        varchar threat_level
        json features
        json strengths
        json weaknesses
    }

    competitor_reports {
        bigint id PK
        bigint project_id UK
        json feature_matrix
        json differentiation_insights
        varchar ai_model
        int tokens_used
    }

    analysis_tasks {
        bigint id PK
        bigint user_id FK
        bigint project_id FK
        varchar task_type
        varchar status
        int progress
        bigint result_id
        json input_params
        datetime completed_at
    }

    reports {
        bigint id PK
        bigint user_id FK
        bigint team_id FK
        bigint project_id FK
        varchar title
        varchar template_code
        text description
        json cover_config
        json blocks
        json settings
        varchar status
        varchar share_token UK
        varchar share_password
        varchar share_permission
        int version
        datetime created_at
        datetime updated_at
    }

    report_versions {
        bigint id PK
        bigint report_id FK
        int version
        json blocks
        varchar changed_by
        text change_description
        bigint created_by_user_id FK
        datetime created_at
    }

    report_schedules {
        bigint id PK
        bigint report_id FK
        tinyint enabled
        varchar cron_expression
        datetime last_run_at
        datetime next_run_at
        json notification_channels
        json notification_targets
        datetime created_at
        datetime updated_at
    }

    report_templates {
        bigint id PK
        varchar code UK
        varchar name
        text description
        int page_count
        json default_blocks
        varchar thumbnail_url
        tinyint is_premium
        datetime created_at
        datetime updated_at
    }

    report_export_tasks {
        bigint id PK
        bigint user_id FK
        bigint report_id FK
        varchar format
        json report_snapshot
        json options
        varchar status
        int progress
        varchar file_name
        varchar file_path
        bigint file_size
        varchar download_token UK
        text error_message
        datetime created_at
        datetime completed_at
        datetime expires_at
    }

    report_share_access_logs {
        bigint id PK
        bigint report_id FK
        varchar share_token
        varchar ip
        varchar user_agent
        varchar referer
        varchar status
        datetime created_at
    }
```

## 表汇总

| 表名 | 行数预期 | 核心用途 |
|------|----------|---------|
| `users` | ~10K | 用户注册与认证 |
| `teams` | ~10K | 团队工作区与 owner/品牌配置 |
| `team_members` | ~50K | 团队成员角色与状态（active/invited/removed） |
| `team_invitations` | ~100K | 邮箱邀请与 7 天有效 token |
| `projects` | ~50K | 分析项目配置（`team_id` 归属团队） |
| `trend_data` | ~10M | 市场趋势时序数据 (最大表) |
| `insight_reports` | ~500K | AI 生成的洞察报告 |
| `personas` | ~250K | 用户画像 (每项目 3-5 个) |
| `competitors` | ~200K | 竞品详情 |
| `competitor_reports` | ~50K | 项目级竞品聚合分析 |
| `analysis_tasks` | ~500K | 异步任务追踪 |
| `data_sources` | ~10 | 全局数据源配置与健康状态 |
| `data_source_user_config` | ~100K | 用户级数据源开关与凭据 |
| `data_sync_logs` | ~1M | 每次同步的日志与统计 |
| `reports` | ~100K | 团队报告内容与封面/分享配置 |
| `report_versions` | ~500K | 报告版本快照（无 HTTP 接口；AI 应用批注建议时写入） |
| `report_schedules` | ~50K | 报告定时生成配置（预留，尚无调度接口） |
| `report_templates` | ~100 | 系统级报告模板与内置模板 |
| `report_export_tasks` | ~100K | 报告导出任务、快照与 7 天下载 token |
| `report_share_access_logs` | ~1M | 分享链接访问日志（IP/UA/referer/结果） |
| `board_tasks` | ~500K | 团队项目看板任务（四状态、排序值与关联资源） |
| `board_comments` | ~2M | 看板任务评论（Markdown 原文与 @ 提及用户） |
| `activity_logs` | ~5M | 团队活动流（看板写操作异步落库） |
| `annotations` | ~500K | 报告内联批注（block 内选区锚点、高亮类型与状态） |
| `annotation_comments` | ~2M | 批注评论（Markdown 原文、@ 提及与 AI 建议标记） |

## 团队协作表

团队是项目、报告与 AI 分析结果的归属单元；`projects.user_id` / `reports.user_id` 保留为创建者审计字段，真正的访问控制使用 `team_id`。

### `teams`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 团队主键 |
| name | VARCHAR(100) | NOT NULL | 团队名称 |
| description | TEXT | NULL | 团队描述 |
| owner_user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE CASCADE | 团队所有者；始终是 admin，不可降级/移除/退出 |
| plan | VARCHAR(20) | NOT NULL DEFAULT 'free' | `free` / `growth` / `enterprise`；本阶段仅存储，不实际计费 |
| brand_config | JSON | NULL | `{logo,primaryColor,watermark}`；仅存储与展示，暂不应用到报告渲染 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | |

索引/外键：`idx_teams_owner (owner_user_id)`、`fk_teams_owner`。

### `team_members`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| team_id | BIGINT | NOT NULL, FK → `teams(id)` ON DELETE CASCADE | |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE CASCADE | |
| role | VARCHAR(20) | NOT NULL | `admin` / `editor` / `viewer`，权限层级 admin > editor > viewer |
| status | VARCHAR(20) | NOT NULL DEFAULT 'active' | `active` / `invited` / `removed`；移除保留记录作为审计 |
| joined_at | DATETIME | NULL | 接受邀请/正式加入时间 |
| invited_at | DATETIME | NULL | 最近一次被邀请时间 |
| removed_at | DATETIME | NULL | 被移除或退出时间 |

唯一索引 `uk_team_members_team_user (team_id, user_id)`；普通索引 `idx_team_members_user_status (user_id, status)`；外键 `fk_team_members_team`、`fk_team_members_user`。

### `team_invitations`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| team_id | BIGINT | NOT NULL, FK → `teams(id)` ON DELETE CASCADE | |
| email | VARCHAR(100) | NOT NULL | 受邀邮箱；接受时与登录用户邮箱忽略大小写匹配 |
| role | VARCHAR(20) | NOT NULL | `admin` / `editor` / `viewer` |
| token | VARCHAR(64) | NOT NULL, UNIQUE | 32 字节 URL-safe Base64 无填充，固定 43 字符 |
| invited_by_user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE CASCADE | 邀请人 |
| status | VARCHAR(20) | NOT NULL DEFAULT 'pending' | `pending` / `accepted` / `expired` / `revoked` |
| expires_at | DATETIME | NOT NULL | 创建 + 7 天；每日 03:30 把过期 pending 置为 expired |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| accepted_at | DATETIME | NULL | 接受时间 |

唯一索引 `uk_team_invitations_token (token)`；普通索引 `idx_team_invitations_team_status (team_id, status)`、`idx_team_invitations_email (email)`；外键 `fk_team_invitations_team`、`fk_team_invitations_inviter`。

### `projects` / `reports` 的 `team_id`

- `projects.team_id BIGINT NOT NULL`，索引 `idx_projects_team`，外键 `fk_projects_team_id → teams(id) ON DELETE CASCADE`。
- `reports.team_id BIGINT NOT NULL`，索引 `idx_reports_team`，外键 `fk_reports_team_id → teams(id) ON DELETE CASCADE`。
- 新建项目/报告自动写入当前团队；列表按 `team_id` 过滤，跨团队资源返回 `8002`。

> **`alert_rules` 不存在**：仓库当前没有告警规则表，团队迁移脚本不创建它。未来新增告警能力时必须带 `team_id NOT NULL` 并复用 `TeamAccessService`。

## 团队看板表（2026-12-05）

看板任务按 `team_id + project_id` 归属，均受当前团队上下文与 `TeamAccessService` 校验。四状态固定为 `todo / in_progress / review / done`；同一项目同一状态内按 `position ASC, id ASC` 排序。

### `board_tasks`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 任务主键 |
| team_id | BIGINT | NOT NULL, FK → `teams(id)` ON DELETE CASCADE | 所属团队 |
| project_id | BIGINT | NOT NULL, FK → `projects(id)` ON DELETE CASCADE | 所属项目 |
| parent_task_id | BIGINT | NULL, FK → `board_tasks(id)` ON DELETE SET NULL | 父任务；仅允许一层父子关系，删除父任务时子任务解绑 |
| title | VARCHAR(200) | NOT NULL | 任务标题 |
| description | TEXT | NULL | 任务描述，前端 TipTap 输出的 HTML |
| status | VARCHAR(20) | NOT NULL DEFAULT 'todo' | `todo` / `in_progress` / `review` / `done` |
| category | VARCHAR(30) | NOT NULL DEFAULT 'research' | `research` / `competitor` / `persona` / `strategy` / `report` / `tech` / `custom` |
| priority | VARCHAR(20) | NOT NULL DEFAULT 'normal' | `low` / `normal` / `high` / `urgent` |
| assignee_id | BIGINT | NULL, FK → `users(id)` ON DELETE SET NULL | 负责人，必须是团队 active 成员 |
| created_by_user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE RESTRICT | 创建者 |
| due_date | DATE | NULL | 截止日期 |
| position | INT | NOT NULL DEFAULT 0 | 同项目同状态内升序；步长 1000，间隙不足时服务端重排 |
| ai_assisted | TINYINT(1) | NOT NULL DEFAULT 0 | 是否 AI 辅助生成 |
| related_report_id | BIGINT | NULL, FK → `reports(id)` ON DELETE SET NULL | 关联报告，需同团队 |
| related_persona_id | BIGINT | NULL, FK → `personas(id)` ON DELETE SET NULL | 关联用户画像，需属于该项目 |
| related_competitor_id | BIGINT | NULL, FK → `competitors(id)` ON DELETE SET NULL | 关联竞品，需属于该项目 |
| completed_at | DATETIME | NULL | `status=done` 时写入，移出 done 时清空 |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP / ON UPDATE | |

索引 `idx_board_tasks_project_status_position (project_id, status, position)`、`idx_board_tasks_team_status (team_id, status)`、`idx_board_tasks_assignee (assignee_id)`、`idx_board_tasks_parent (parent_task_id)`、`idx_board_tasks_related_report (related_report_id)`；外键 `fk_board_tasks_team/project/parent/assignee/created_by/related_report/related_persona/related_competitor`。

### `board_comments`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 评论主键 |
| task_id | BIGINT | NOT NULL, FK → `board_tasks(id)` ON DELETE CASCADE | 所属任务 |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE RESTRICT | 评论者 |
| content | TEXT | NOT NULL | Markdown 原文（1–5000 字符） |
| mentioned_users | JSON | NULL | 解析出的提及用户 ID 数组，如 `[3,7]`（含作者本人） |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP / ON UPDATE | |

索引 `idx_board_comments_task_created (task_id, created_at)`；外键 `fk_board_comments_task`、`fk_board_comments_user`。

### `activity_logs`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 活动主键 |
| team_id | BIGINT | NOT NULL, FK → `teams(id)` ON DELETE CASCADE | 所属团队 |
| user_id | BIGINT | NULL, FK → `users(id)` ON DELETE SET NULL | 操作者；系统/AI 活动为 NULL |
| actor_type | VARCHAR(20) | NOT NULL | `user` / `ai` / `system` |
| action | VARCHAR(50) | NOT NULL | `created` / `updated` / `moved` / `commented` / `completed` / `assigned` / `deleted` / `mentioned` |
| entity_type | VARCHAR(50) | NOT NULL | 实体类型；本阶段为 `task` |
| entity_id | BIGINT | NOT NULL | 实体 ID |
| metadata | JSON | NULL | 变更详情，如 `{title,oldStatus,newStatus,oldIndex,newIndex}` |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | 活动时间 |

索引 `idx_activity_logs_team_created (team_id, created_at)`、`idx_activity_logs_entity (entity_type, entity_id)`；外键 `fk_activity_logs_team`、`fk_activity_logs_user`。

> 迁移脚本：`db/migrations/2026-12-05-kanban-board.sql`（三张表，`CREATE TABLE IF NOT EXISTS`，可重复执行）；生产环境关闭 `spring.sql.init`，升级时必须手动执行。全新环境由 `db/init.sql` 建表。

## 报告系统表（Phase 3）

报告模块共六张表。`report_templates` 是**系统级模板**（没有 `user_id`，所有登录用户可读、管理员可写）；`report_versions` 没有独立 HTTP 接口，但批注「应用 AI 建议」会写入版本快照；`report_schedules` 仍是**预留能力**，尚无对应接口；`reports` 的分享字段已由 `/api/v2/reports/{id}/share` 管理，`report_export_tasks` 与 `report_share_access_logs` 支撑导出和公开分享。分享密码哈希永不返回，只返回 `hasSharePassword`。

### `reports`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 报告主键 |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE CASCADE | 报告创建者，保留为审计字段；访问控制按 `team_id` |
| team_id | BIGINT | NOT NULL, FK → `teams(id)` ON DELETE CASCADE | 所属团队，创建时取当前团队，创建后不可修改 |
| project_id | BIGINT | NOT NULL, FK → `projects(id)` ON DELETE CASCADE | 关联项目，创建后不可修改 |
| title | VARCHAR(200) | NOT NULL | 报告标题 |
| template_code | VARCHAR(50) | NULL | 来源模板编码，非外键；空字符串可清空 |
| description | TEXT | NULL | 报告描述 |
| cover_config | JSON | NULL | `{subtitle,brandLogo,brandColor}`，未传存 `{}`，空白字符串归一化为 `null` |
| blocks | JSON | NOT NULL | 报告内容块数组，服务端经 `ReportBlockValidator` 校验后序列化 |
| settings | JSON | NULL | `{showDataSources,showCharts,showLogo}`，缺失布尔项补 `true` |
| status | VARCHAR(20) | NOT NULL DEFAULT 'draft' | `draft` / `published` / `archived`；删除即归档 |
| share_token | VARCHAR(64) | NULL, UNIQUE | 分享 token（32 字节随机值 Base64 URL 无填充，43 字符）；关闭分享/归档时清空 |
| share_password | VARCHAR(255) | NULL | 分享密码 BCrypt 哈希；为空表示无密码 |
| share_permission | VARCHAR(20) | NOT NULL DEFAULT 'view' | 本阶段仅 `view`；`comment`/`edit` 未开放 |
| version | INT | NOT NULL DEFAULT 1 | 编辑版本号；每次 PUT +1，归档不变 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | |

索引/外键：`uk_reports_share_token (share_token)`、`idx_reports_user_updated (user_id, updated_at)`、`idx_reports_team (team_id)`、`idx_reports_project (project_id)`、`idx_reports_status (status)`；`fk_reports_user_id`、`fk_reports_team_id`、`fk_reports_project_id`。

### `report_versions`

无独立 HTTP 接口；批注应用 AI 建议时以 `changed_by=ai` 写入完整快照。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| report_id | BIGINT | NOT NULL, FK → `reports(id)` ON DELETE CASCADE | |
| version | INT | NOT NULL | 对应报告版本号 |
| blocks | JSON | NOT NULL | 该版本完整 blocks 快照 |
| changed_by | VARCHAR(20) | NOT NULL | `manual` / `ai` / `scheduled` |
| change_description | TEXT | NULL | 变更说明 |
| created_by_user_id | BIGINT | NULL, FK → `users(id)` ON DELETE SET NULL | AI/定时任务可能无用户 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |

唯一索引 `uk_report_versions_report_version (report_id, version)`。

### `report_schedules`（预留）

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| report_id | BIGINT | NOT NULL, UNIQUE, FK → `reports(id)` ON DELETE CASCADE | 一个报告一条配置 |
| enabled | TINYINT(1) | NOT NULL DEFAULT 1 | |
| cron_expression | VARCHAR(100) | NOT NULL | Spring cron |
| last_run_at | DATETIME | NULL | |
| next_run_at | DATETIME | NULL | |
| notification_channels | JSON | NULL | `["email","slack","wechat_work"]` |
| notification_targets | JSON | NULL | 邮箱/webhook URL 列表 |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |

唯一索引 `uk_report_schedules_report_id (report_id)`。

### `report_templates`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| code | VARCHAR(50) | NOT NULL, UNIQUE | 模板编码，创建后不可修改 |
| name | VARCHAR(100) | NOT NULL | |
| description | TEXT | NULL | |
| page_count | INT | NOT NULL DEFAULT 1 | 页数 1–1000 |
| default_blocks | JSON | NOT NULL | 默认 blocks，与报告使用同一套校验 |
| thumbnail_url | VARCHAR(500) | NULL | |
| is_premium | TINYINT(1) | NOT NULL DEFAULT 0 | |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | 管理员维护所需审计时间 |

内置模板通过 `INSERT IGNORE` 写入：`full_analysis`（完整市场分析）、`investor_brief`（投资人简报）、`competitor_quickview`（竞品速览）。内置模板允许管理员修改，但不可删除。

## 报告导出与分享表（Phase 3）

### `report_export_tasks`

每次导出创建一个任务，POST 时对报告内容做快照，worker 只读快照；任务与文件默认保留 7 天。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 任务主键 |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE CASCADE | 任务所有者 |
| report_id | BIGINT | NOT NULL, FK → `reports(id)` ON DELETE CASCADE | 报告 ID |
| format | VARCHAR(20) | NOT NULL | `pdf` / `ppt` / `excel` |
| report_snapshot | JSON | NOT NULL | 请求时的 `projectId/title/description/coverConfig/settings/blocks/version` 快照 |
| options | JSON | NOT NULL | `showDataSources/showCharts/showLogo/includeRawAppendix` |
| status | VARCHAR(20) | NOT NULL DEFAULT 'pending' | `pending` / `running` / `completed` / `failed` |
| progress | INT | NOT NULL DEFAULT 0 | 0–100，进度落库 |
| file_name | VARCHAR(255) | NULL | 下载文件名 `{清洗后标题}_{yyyyMMdd}.{ext}` |
| file_path | VARCHAR(500) | NULL | 服务端路径 `{storageDir}/{taskId}.{ext}` |
| file_size | BIGINT | NULL | 文件字节数 |
| download_token | VARCHAR(64) | NULL, UNIQUE | 不可猜的下载 token（7 天有效，非一次性） |
| error_message | TEXT | NULL | 失败原因（最多 1000 字符） |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | 创建时间 |
| completed_at | DATETIME | NULL | 完成时间 |
| expires_at | DATETIME | NULL | 过期时间，默认创建 + 7 天；每日 03:00 清理 |

索引/外键：`uk_report_export_download_token (download_token)`、`idx_report_export_user_created (user_id, created_at)`、`idx_report_export_report (report_id)`、`idx_report_export_status (status)`；`fk_report_export_user_id`、`fk_report_export_report_id`。

### `report_share_access_logs`

公开分享页每次成功访问、缺少密码或密码错误各写一条；未知/已关闭 token 不落库。写日志失败只 WARN，不影响访问。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 日志主键 |
| report_id | BIGINT | NOT NULL, FK → `reports(id)` ON DELETE CASCADE | 报告 ID |
| share_token | VARCHAR(64) | NOT NULL | 冗余分享 token，便于按链接统计 |
| ip | VARCHAR(45) | NULL | 客户端 IP（优先 `X-Real-IP`，其次 XFF 最后一跳，最后 remoteAddr），截断到 45 字符 |
| user_agent | VARCHAR(500) | NULL | User-Agent，截断到 500 字符 |
| referer | VARCHAR(500) | NULL | Referer，截断到 500 字符 |
| status | VARCHAR(20) | NOT NULL | `success` / `password_required` / `password_invalid` |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | 访问时间 |

索引/外键：`idx_share_log_report_created (report_id, created_at)`、`idx_share_log_token_created (share_token, created_at)`；`fk_share_log_report_id`。

## 报告批注表（2026-12-05）

批注锚定到报告某个 block 内的文本区间；报告内容变化后依靠文本指纹与前后上下文重新定位。批注与评论均按报告所属团队做权限校验（viewer 可查看/讨论，editor 可解决/删除/转任务/应用 AI），`user_id` 仅表示创建者/评论者。

### `annotations`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 批注主键 |
| report_id | BIGINT | NOT NULL, FK → `reports(id)` ON DELETE CASCADE | 所属报告 |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE RESTRICT | 创建者 |
| block_id | VARCHAR(50) | NOT NULL | 报告 `blocks[].id`，分页块 `page_break` 不允许批注 |
| selection | JSON | NOT NULL | `{startOffset,endOffset,text,prefix,suffix}`，偏移为 block `textContent` 的 UTF-16 字符偏移；`text` ≤2000，`prefix/suffix` ≤32 |
| highlight_type | VARCHAR(20) | NOT NULL DEFAULT 'discussion' | `discussion`（黄）/ `info`（蓝） |
| status | VARCHAR(20) | NOT NULL DEFAULT 'open' | `open` / `resolved` / `converted_to_task` |
| resolved_by_user_id | BIGINT | NULL, FK → `users(id)` ON DELETE SET NULL | 解决/转任务操作者 |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP / ON UPDATE | |
| resolved_at | DATETIME | NULL | 解决或转任务时间 |

索引 `idx_annotations_report_status (report_id, status)`、`idx_annotations_report_block (report_id, block_id)`、`idx_annotations_user (user_id)`；外键 `fk_annotations_report_id`、`fk_annotations_user_id`、`fk_annotations_resolved_by`。

### `annotation_comments`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | 评论主键 |
| annotation_id | BIGINT | NOT NULL, FK → `annotations(id)` ON DELETE CASCADE | 所属批注 |
| user_id | BIGINT | NOT NULL, FK → `users(id)` ON DELETE RESTRICT | 评论者；AI 评论归属批注作者或操作者 |
| content | TEXT | NOT NULL | Markdown 原文（1–5000 字符），AI 超长输出截断到 5000 |
| mentioned_users | JSON | NULL | 解析出的提及用户 ID 数组（含作者本人），通知列表排除作者 |
| is_ai_generated | TINYINT(1) | NOT NULL DEFAULT 0 | 1 表示 AI 共识/建议评论 |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP / ON UPDATE | |

索引 `idx_annotation_comments_annotation_created (annotation_id, created_at)`；外键 `fk_annotation_comments_annotation_id`、`fk_annotation_comments_user_id`。

> 迁移脚本：`db/migrations/2026-12-05-report-annotations.sql`（两张表，`CREATE TABLE IF NOT EXISTS`，可重复执行）；生产环境关闭 `spring.sql.init`，升级时必须手动执行。全新环境由 `db/init.sql` 建表。

## 关键索引策略

| 表 | 索引 | 场景 |
|----|------|------|
| `trend_data` | `uk_trend_data` (五元组唯一) | 幂等写入, INSERT IGNORE |
| `trend_data` | `idx_trend_project_source_metric_date` | 仪表盘聚合查询 |
| `data_sync_logs` | `idx_dsl_source_started` | 按源统计同步日志 |
| `data_sync_logs` | `idx_dsl_started` | 统计按 `started_at` 过滤 |
| `data_source_user_config` | `uk_user_source` (`user_id`, `source_id`) | 用户配置唯一 |
| `projects` | `idx_user_id` + `idx_status` | 创建者审计与项目状态筛选 |
| `projects` | `idx_projects_team` | 按当前团队查询项目列表 |
| `reports` | `idx_reports_team` | 按当前团队查询报告列表 |
| `team_members` | `uk_team_members_team_user` | 团队成员唯一，Filter/TeamAccessService 按此查找 |
| `team_members` | `idx_team_members_user_status` | 用户 active 团队列表与默认团队兜底 |
| `team_invitations` | `uk_team_invitations_token` | 邀请 token 唯一定位 |
| `team_invitations` | `idx_team_invitations_team_status` + `idx_team_invitations_email` | 团队邀请列表与同邮箱 pending 去重 |
| `analysis_tasks` | `idx_task_type_status` | 轮询 pending 任务 |
| `insight_reports` | `idx_project_id` + `idx_status` | 项目报告列表 |
| `reports` | `idx_reports_user_updated` | 按用户报告列表（`updated_at DESC`） |
| `reports` | `idx_reports_project` + `idx_reports_status` | 按项目/状态筛选 |
| `reports` | `uk_reports_share_token` | 分享 token 唯一（公开分享按此查找） |
| `report_versions` | `uk_report_versions_report_version` | 版本快照唯一 |
| `report_schedules` | `uk_report_schedules_report_id` | 每报告一条定时配置 |
| `report_templates` | `uk_report_templates_code` | 模板编码唯一 |
| `report_export_tasks` | `uk_report_export_download_token` | 下载 token 唯一定位 |
| `report_export_tasks` | `idx_report_export_user_created` + `idx_report_export_status` | 按用户/状态查询与过期清理 |
| `report_export_tasks` | `idx_report_export_report` | 按报告查询导出任务 |
| `report_share_access_logs` | `idx_share_log_report_created` | 所有者分页查看访问日志 |
| `report_share_access_logs` | `idx_share_log_token_created` | 按分享链接统计访问 |
| `board_tasks` | `idx_board_tasks_project_status_position` | 看板按项目/状态加载并按 position 排序 |
| `board_tasks` | `idx_board_tasks_team_status` + `idx_board_tasks_assignee` | 团队任务统计与负责人筛选 |
| `board_tasks` | `idx_board_tasks_parent` | 子任务计数与解绑 |
| `board_tasks` | `idx_board_tasks_related_report` | 关联报告查询与外键约束 |
| `board_comments` | `idx_board_comments_task_created` | 任务评论升序列表与评论数聚合 |
| `activity_logs` | `idx_activity_logs_team_created` | 团队活动流按 `id DESC` 游标分页 |
| `activity_logs` | `idx_activity_logs_entity` | 单任务活动历史 |
| `annotations` | `idx_annotations_report_status` | 报告批注列表与状态筛选 |
| `annotations` | `idx_annotations_report_block` | 批注层按 block 聚合高亮 |
| `annotations` | `idx_annotations_user` | 用户批注审计与统计 |
| `annotation_comments` | `idx_annotation_comments_annotation_created` | 线程评论按时间升序加载 |

> 升级旧库时，`uk_trend_data` 建索引前会先按 `(project_id, LEFT(keyword,50), source, metric_type, data_date)` 删除重复行（保留 id 最小的一条），迁移脚本见 `db/migrations/2026-12-01-multi-datasource.sql`。
>
> `projects.competitor_apps` 与 weibo `base_url` 修正见 `db/migrations/2026-12-02-real-connectors.sql`；已有数据库必须手动执行（生产环境关闭了 `spring.sql.init`）。
>
> 报告系统四张表与内置模板种子见 `db/migrations/2026-12-03-report-system.sql`（`CREATE TABLE IF NOT EXISTS` + `INSERT IGNORE`，可重复执行）；已有数据库同样需手动执行。
>
> 报告导出任务与分享访问日志见 `db/migrations/2026-12-04-report-export-share.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行）；生产环境关闭了 `spring.sql.init`，升级时必须手动执行。
>
> 团队协作三张表与 `projects.team_id` / `reports.team_id` 见 `db/migrations/2026-12-04-team-collaboration.sql`。脚本按 `CREATE TABLE IF NOT EXISTS → 加 nullable team_id → 默认团队与回填 → MODIFY NOT NULL → 索引/外键` 顺序执行，通过 `INFORMATION_SCHEMA` 判断实现幂等；**`team_id` 最终为 `NOT NULL`，升级时必须在启动新版后端前执行，并先备份数据库**。
>
> 团队看板三张表（`board_tasks` / `board_comments` / `activity_logs`）见 `db/migrations/2026-12-05-kanban-board.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行）；生产环境同样需手动执行。
>
> 报告批注两张表（`annotations` / `annotation_comments`）见 `db/migrations/2026-12-05-report-annotations.sql`（`CREATE TABLE IF NOT EXISTS`，可重复执行）；`init.sql` 已同步建表。

## JSON 列说明

Phase 1 使用 MySQL JSON 类型存储动态结构:

- `projects.keywords` — `["关键词1", "关键词2"]`
- `projects.competitors` — `["竞品1", "竞品2"]`
- `projects.competitor_apps` — `[{"name": "微信", "appId": "414478124"}]`（App Store 竞品 app 映射，name 同时作为采集 keyword）
- `insight_reports.dimensions` — `{"demandStrength": 85, "competitionSaturation": 60, "growthPotential": 78, "entryBarrier": 45}`（camelCase，与 `InsightResult`/前端契约一致）
- `insight_reports.pain_points` — `[{"title":"...", "severity":"high", "desc":"..."}]`
- `competitors.features` — `{"feature_a": "yes", "feature_b": "partial"}`
- `personas.decision_params` — `{"payment_willingness": "high", ...}`
- `data_sources.config` / `data_source_user_config.custom_config` — 敏感键（`api_key`、`access_key`、`secret`、`token`、`password`）以 AES-256-GCM 加密存储，值为 `enc:v1:<Base64(IV‖密文)>`；不带前缀的历史明文仍可读取
- `teams.brand_config` — `{"logo":null,"primaryColor":"#RRGGBB","watermark":null}`；本期只存储/展示，不覆盖报告 `cover_config`
- `trend_data.raw_data` — 命中的原始条目 JSON 备份
- `reports.blocks` / `report_templates.default_blocks` — 内容块数组，元素为 `{id,type,order,config,data}`；`type` 限定 13 种，最多 200 个、序列化后不超过 1 MiB
- `reports.cover_config` — `{"subtitle":null,"brandLogo":null,"brandColor":"#RRGGBB"}`；空白字符串在写入前归一化为 `null`，三个字段都为空时存 `{}`
- `reports.settings` — `{"showDataSources":true,"showCharts":true,"showLogo":true}`
- `report_schedules.notification_channels` / `notification_targets` — 预留的通知渠道与目标列表
- `report_export_tasks.report_snapshot` — 请求时的报告快照（`projectId/title/description/coverConfig/settings/blocks/version`），worker 只读快照，导出期间的编辑不影响正在生成的文件
- `report_export_tasks.options` — `{"showDataSources":true,"showCharts":true,"showLogo":true,"includeRawAppendix":false}`
- `board_comments.mentioned_users` — 用户 ID 数组，如 `[3,7]`；存储解析出的全部提及用户（含作者本人），只有通知列表排除作者
- `activity_logs.metadata` — 活动详情对象，如 `{"title":"梳理竞品定价","oldStatus":"todo","newStatus":"done","oldIndex":2,"newIndex":0}`
- `annotations.selection` — `{"startOffset":12,"endOffset":20,"text":"目标文本","prefix":"前文……","suffix":"后文……"}`；偏移是 block `textContent` 的 UTF-16 字符偏移，`prefix/suffix` 最多 32 字符
- `annotation_comments.mentioned_users` — 用户 ID 数组，如 `[3,7]`；存储解析出的全部提及用户（含作者），只有 WebSocket `mention` 通知排除作者

**注意**: 使用 MyBatis-Plus 的 `JacksonTypeHandler` 序列化 JSON 列时, Mapper 必须配置 `@TableName(autoResultMap = true)` + `@TableField(typeHandler = JacksonTypeHandler.class)`, 否则 SELECT 查询中 JSON 字段返回 null。

详见: `backend/src/main/resources/db/init.sql` (完整建表语句)