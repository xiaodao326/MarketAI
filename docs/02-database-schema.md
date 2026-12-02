# 02 — 数据库 Schema 设计

> 状态: Phase 1 骨架 | 最后更新: 2026-05-14

## ER 图

```mermaid
erDiagram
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

    projects {
        bigint id PK
        bigint user_id FK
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
```

## 表汇总

| 表名 | 行数预期 | 核心用途 |
|------|----------|---------|
| `users` | ~10K | 用户注册与认证 |
| `projects` | ~50K | 分析项目配置 |
| `trend_data` | ~10M | 市场趋势时序数据 (最大表) |
| `insight_reports` | ~500K | AI 生成的洞察报告 |
| `personas` | ~250K | 用户画像 (每项目 3-5 个) |
| `competitors` | ~200K | 竞品详情 |
| `competitor_reports` | ~50K | 项目级竞品聚合分析 |
| `analysis_tasks` | ~500K | 异步任务追踪 |
| `data_sources` | ~10 | 全局数据源配置与健康状态 |
| `data_source_user_config` | ~100K | 用户级数据源开关与凭据 |
| `data_sync_logs` | ~1M | 每次同步的日志与统计 |

## 关键索引策略

| 表 | 索引 | 场景 |
|----|------|------|
| `trend_data` | `uk_trend_data` (五元组唯一) | 幂等写入, INSERT IGNORE |
| `trend_data` | `idx_trend_project_source_metric_date` | 仪表盘聚合查询 |
| `data_sync_logs` | `idx_dsl_source_started` | 按源统计同步日志 |
| `data_sync_logs` | `idx_dsl_started` | 统计按 `started_at` 过滤 |
| `data_source_user_config` | `uk_user_source` (`user_id`, `source_id`) | 用户配置唯一 |
| `projects` | `idx_user_id` + `idx_status` | 用户项目列表筛选 |
| `analysis_tasks` | `idx_task_type_status` | 轮询 pending 任务 |
| `insight_reports` | `idx_project_id` + `idx_status` | 项目报告列表 |

> 升级旧库时，`uk_trend_data` 建索引前会先按 `(project_id, LEFT(keyword,50), source, metric_type, data_date)` 删除重复行（保留 id 最小的一条），迁移脚本见 `db/migrations/2026-12-01-multi-datasource.sql`。
>
> `projects.competitor_apps` 与 weibo `base_url` 修正见 `db/migrations/2026-12-02-real-connectors.sql`；已有数据库必须手动执行（生产环境关闭了 `spring.sql.init`）。

## JSON 列说明

Phase 1 使用 MySQL JSON 类型存储动态结构:

- `projects.keywords` — `["关键词1", "关键词2"]`
- `projects.competitors` — `["竞品1", "竞品2"]`
- `projects.competitor_apps` — `[{"name": "微信", "appId": "414478124"}]`（App Store 竞品 app 映射，name 同时作为采集 keyword）
- `insight_reports.dimensions` — `{"demand_strength": 85, ...}`
- `insight_reports.pain_points` — `[{"title":"...", "severity":"high", "desc":"..."}]`
- `competitors.features` — `{"feature_a": "yes", "feature_b": "partial"}`
- `personas.decision_params` — `{"payment_willingness": "high", ...}`
- `data_sources.config` / `data_source_user_config.custom_config` — 敏感键（`api_key`、`access_key`、`secret`、`token`、`password`）以 AES-256-GCM 加密存储，值为 `enc:v1:<Base64(IV‖密文)>`；不带前缀的历史明文仍可读取
- `trend_data.raw_data` — 命中的原始条目 JSON 备份

**注意**: 使用 MyBatis-Plus 的 `JacksonTypeHandler` 序列化 JSON 列时, Mapper 必须配置 `@TableName(autoResultMap = true)` + `@TableField(typeHandler = JacksonTypeHandler.class)`, 否则 SELECT 查询中 JSON 字段返回 null。

详见: `backend/src/main/resources/db/init.sql` (完整建表语句)