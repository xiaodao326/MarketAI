# 报告系统数据模型与 CRUD 设计

> 状态：已确认 / 已实现 | 日期：2026-12-03 | 范围：后端（`/api/v1`）

## 1. 意图与目标

为 MarketAI 增加“报告”领域：用户把项目分析结果组织成可分享、可版本化、可定时生成的报告。本阶段先交付数据模型和最小可用后端，为后续报告编辑器、版本历史、定时生成和分享页打基础。

**本阶段目标**

- 新增 `reports`、`report_versions`、`report_schedules`、`report_templates` 四张表，含索引、外键与迁移脚本。
- 实现报告 CRUD：创建（可直接套用模板）、分页列表、详情、更新、归档。
- 实现模板管理：所有登录用户可读；管理员可新增、修改、删除自定义模板；内置模板不可删除。
- `blocks` 使用 JSON 数组存储，服务端做结构与安全校验，对外返回结构化数组。
- 内置三套模板：`full_analysis`、`investor_brief`、`competitor_quickview`。

**非目标（本阶段不做）**

- 版本快照写入、版本列表/恢复接口（只建表、实体、Mapper）。
- 定时生成的实际调度与通知（只建表、实体、Mapper）。
- 分享链接的生成、密码校验、公开访问接口（只保留字段）。
- 报告渲染、PDF 导出、AI 自动填充 blocks、前端页面。
- 报告并发编辑的乐观锁。

**反面目标（即使功能“能跑”也不接受）**

- 为了省事把 `blocks` 当成无校验字符串直接落库。
- 跨用户读取/修改报告。
- 模板写接口对普通用户开放。
- 删除报告时物理删除历史数据。

## 2. 现状与约束

- 仓库为 Spring Boot 3.2.3 + Java 21 + MyBatis-Plus 3.5.5 + MySQL 8；接口统一返回 `Result<T>`，成功 `code=0`。
- 项目归属校验模式：`getAndCheckOwnership`，不存在抛 `PROJECT_NOT_FOUND`，不属于当前用户抛 `PROJECT_FORBIDDEN`。
- 管理员判定统一用 `AdminChecker`（`marketai.admin.emails`）。
- 现有 JSON 列（`InsightReport` 等）以 `String` 存储，由 Service 用 `ObjectMapper` 解析；本设计沿用。
- `SecurityConfig` 默认所有接口需登录；本阶段不新增匿名接口。
- `spring.sql.init` 在开发环境每次启动执行 `db/init.sql`；生产关闭，需手动执行迁移脚本。
- 注释、UI 文案、文档使用中文；新增业务错误加到 `ResultCode`。

## 3. 实现方式

考虑过三种：

1. **JSON 字符串 + Service 校验（已选）**：实体字段为 `String`，Service 用 Jackson 转 `List<ReportBlock>`，集中校验后序列化落库；VO 返回结构化数组。与现有 JSON 列约定一致，版本快照可直接复用原始 JSON。
2. **TypeHandler 强类型映射**：实体直接持有 `List<ReportBlock>`。Service 更薄，但需自定义 TypeHandler，且 `config`/`data` 仍是 `Map`，与仓库现有约定不一致。
3. **独立 `report_blocks` 表**：每块一行。SQL 能力更强，但与指定的 `blocks` JSON 模型冲突，版本快照需复制行，复杂度高。

选择方案 1。

## 4. 数据模型

所有表 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`。

### 4.1 `reports`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| user_id | BIGINT | NOT NULL | 报告所有者 |
| project_id | BIGINT | NOT NULL | 关联项目 |
| title | VARCHAR(200) | NOT NULL | 标题 |
| template_code | VARCHAR(50) | NULL | 来源模板编码，非外键 |
| description | TEXT | NULL | 描述 |
| cover_config | JSON | NULL | `{subtitle,brandLogo,brandColor}` |
| blocks | JSON | NOT NULL | 报告内容块数组 |
| settings | JSON | NULL | `{showDataSources,showCharts,showLogo}` |
| status | VARCHAR(20) | NOT NULL DEFAULT 'draft' | draft/published/archived |
| share_token | VARCHAR(64) | NULL, UNIQUE | 预留分享 token |
| share_password | VARCHAR(255) | NULL | 预留，BCrypt 哈希 |
| share_permission | VARCHAR(20) | NOT NULL DEFAULT 'view' | view/comment/edit |
| version | INT | NOT NULL DEFAULT 1 | 编辑版本号 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | |

索引/外键：

- `uk_reports_share_token (share_token)`
- `idx_reports_user_updated (user_id, updated_at)`
- `idx_reports_project (project_id)`
- `idx_reports_status (status)`
- `fk_reports_user_id → users(id) ON DELETE CASCADE`
- `fk_reports_project_id → projects(id) ON DELETE CASCADE`

`updated_at` 完全由数据库 `ON UPDATE CURRENT_TIMESTAMP` 维护：实体字段标注 `@TableField(updateStrategy = FieldStrategy.NEVER)`，Java 代码不再调用 `LocalDateTime.now()` 写入，避免 JVM 时区（容器 UTC）与数据库（+08:00）不一致导致时间偏移。`report_templates.updated_at` 同样处理。

### 4.2 `report_versions`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| report_id | BIGINT | NOT NULL | |
| version | INT | NOT NULL | 对应报告版本号 |
| blocks | JSON | NOT NULL | 该版本完整 blocks 快照 |
| changed_by | VARCHAR(20) | NOT NULL | manual/ai/scheduled |
| change_description | TEXT | NULL | |
| created_by_user_id | BIGINT | NULL | AI/定时任务可能无用户 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |

索引/外键：

- `uk_report_versions_report_version (report_id, version)`
- `fk_report_versions_report_id → reports(id) ON DELETE CASCADE`
- `fk_report_versions_user_id → users(id) ON DELETE SET NULL`

### 4.3 `report_schedules`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| report_id | BIGINT | NOT NULL, UNIQUE | 一个报告一条配置 |
| enabled | TINYINT(1) | NOT NULL DEFAULT 1 | |
| cron_expression | VARCHAR(100) | NOT NULL | Spring cron |
| last_run_at | DATETIME | NULL | |
| next_run_at | DATETIME | NULL | |
| notification_channels | JSON | NULL | `["email","slack","wechat_work"]` |
| notification_targets | JSON | NULL | 邮箱/webhook URL 列表 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | |

索引/外键：

- `uk_report_schedules_report_id (report_id)`
- `fk_report_schedules_report_id → reports(id) ON DELETE CASCADE`

### 4.4 `report_templates`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT | |
| code | VARCHAR(50) | NOT NULL, UNIQUE | 模板编码 |
| name | VARCHAR(100) | NOT NULL | |
| description | TEXT | NULL | |
| page_count | INT | NOT NULL DEFAULT 1 | |
| default_blocks | JSON | NOT NULL | 默认 blocks |
| thumbnail_url | VARCHAR(500) | NULL | |
| is_premium | TINYINT(1) | NOT NULL DEFAULT 0 | |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | 补充字段 |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | 补充字段 |

`created_at`/`updated_at` 不在原始字段清单中，属于本次补充：模板由管理员维护，需要审计时间。

### 4.5 内置模板种子

通过 `db/init.sql` 与迁移脚本中的 `INSERT IGNORE` 写入，按 `code` 幂等。内置编码同时受删除保护。

| code | name | page_count | is_premium |
|---|---|---|---|
| full_analysis | 完整市场分析 | 12 | 0 |
| investor_brief | 投资人简报 | 4 | 1 |
| competitor_quickview | 竞品速览 | 3 | 0 |

默认 blocks：

```json
// full_analysis
[
  {"id":"cover","type":"cover","order":0,"config":{"subtitle":""},"data":{}},
  {"id":"score","type":"score","order":1,"config":{},"data":{}},
  {"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"30d","chartType":"line"},"data":{}},
  {"id":"bar","type":"bar_chart","order":3,"config":{"metrics":["search"]},"data":{}},
  {"id":"pie","type":"pie_chart","order":4,"config":{"metric":"social"},"data":{}},
  {"id":"radar","type":"radar","order":5,"config":{},"data":{}},
  {"id":"persona","type":"persona","order":6,"config":{},"data":{}},
  {"id":"pain","type":"pain_points","order":7,"config":{},"data":{}},
  {"id":"opportunity","type":"opportunity_grid","order":8,"config":{},"data":{}},
  {"id":"insight","type":"ai_insight","order":9,"config":{"content":"","autoRefresh":false},"data":{}},
  {"id":"text","type":"rich_text","order":10,"config":{"html":""},"data":{}}
]
```

```json
// investor_brief
[
  {"id":"cover","type":"cover","order":0,"config":{"subtitle":"投资简报"},"data":{}},
  {"id":"score","type":"score","order":1,"config":{},"data":{}},
  {"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"90d","chartType":"line"},"data":{}},
  {"id":"opportunity","type":"opportunity_grid","order":3,"config":{},"data":{}},
  {"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}
]
```

```json
// competitor_quickview
[
  {"id":"cover","type":"cover","order":0,"config":{"subtitle":"竞品速览"},"data":{}},
  {"id":"bar","type":"bar_chart","order":1,"config":{"metrics":["social"]},"data":{}},
  {"id":"radar","type":"radar","order":2,"config":{},"data":{}},
  {"id":"table","type":"table","order":3,"config":{},"data":{}},
  {"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}
]
```

## 5. blocks 合约与校验

```json
{
  "id": "block_uuid_1",
  "type": "cover|score|trend_chart|bar_chart|pie_chart|radar|table|persona|pain_points|opportunity_grid|ai_insight|rich_text|page_break",
  "order": 0,
  "config": {},
  "data": {}
}
```

服务端规则（集中在 `ReportBlockValidator`）：

1. `blocks` 必须可解析为 JSON 数组；空数组在任何状态都允许，`published` 不强制至少一个块。
2. 最多 **200** 个块；序列化后 UTF-8 最大 **1 MiB**。
3. `id` 非空、≤64 字符、在报告内唯一。
4. `type` 必须是上述 13 种之一。
5. `order` 非空、≥0、在报告内唯一；不要求连续，服务端不改写顺序。
6. `config`、`data` 必须是 JSON 对象；`null` 归一化为 `{}`。
7. 校验失败统一抛 `REPORT_BLOCK_INVALID(7007)`，消息指出第几个块/哪个字段。
8. 不校验各 `type` 的 `config` 内部字段：不同块类型由渲染器解释，AI 生成内容不可预知；本阶段只保证结构安全。

`cover_config` 校验：

- `subtitle` ≤200 字符；`brandLogo` ≤500 字符；`brandColor` 为空或匹配 `^#[0-9A-Fa-f]{6}$`，空白归一化为 null。
- 未传时存 `{}`。

`settings` 未传时使用默认值，并在创建时落库：

```json
{"showDataSources": true, "showCharts": true, "showLogo": true}
```

## 6. API 设计

所有接口前缀 `/api/v1`，返回 `Result<T>`。报告接口均校验当前用户所有权；模板读接口要求登录，写接口要求管理员。

### 6.1 报告

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/reports` | 创建报告 |
| GET | `/reports` | 当前用户报告分页列表 |
| GET | `/reports/{id}` | 报告详情 |
| PUT | `/reports/{id}` | 部分更新 |
| DELETE | `/reports/{id}` | 归档（status=archived） |

**创建请求**

```json
{
  "projectId": 12,
  "title": "AI 客服市场分析",
  "templateCode": "full_analysis",
  "description": "2026 Q4 市场扫描",
  "coverConfig": {"subtitle":"2026 Q4","brandLogo":"https://example.com/logo.png","brandColor":"#4F46E5"},
  "settings": {"showDataSources":true,"showCharts":true,"showLogo":true},
  "status": "draft",
  "blocks": null
}
```

- `projectId`、`title` 必填；`title` ≤200。
- `templateCode` 可空；非空时必须存在于 `report_templates`，否则 `REPORT_TEMPLATE_NOT_FOUND(7003)`。
- `blocks` 为 `null`/缺省且指定了模板时，复制模板的 `default_blocks`；`blocks` 显式传空数组则不复制。
- `status` 缺省 `draft`，只允许 draft/published/archived。
- 创建后 `version=1`。

**更新请求（部分更新）**

- `projectId` 不可修改；请求中出现也忽略。报告与项目在创建时绑定，避免把报告挂到他人项目。
- `title`：非空时更新，不允许清空。
- `description`：缺省/null 不修改；空字符串表示清空。
- `templateCode`：缺省/null 不修改；空字符串表示移除模板；其他值必须存在。修改模板不会自动改写已有 blocks。
- `coverConfig`：缺省/null 不修改；传对象则**整体替换**，未提供的子字段为 null。
- `settings`：缺省/null 不修改；传对象则按默认值补齐缺失的布尔项后**整体替换**（`{}` 等价于全默认）。
- `blocks`：缺省/null 不修改；传数组则**整体替换**（`[]` 清空）。
- `status`：缺省/null 不修改。
- 每次成功更新 `version += 1`；`updated_at` 由数据库维护。

**列表**

`GET /reports?page=1&size=12&projectId=&status=&keyword=&templateCode=`

- 默认排除 `archived`；显式传 `status` 时按该状态过滤。
- `keyword` 模糊匹配 title/description。
- `size` 限制 1–100，默认 12；按 `updated_at DESC`。
- 返回 `records/total/page/size/pages`，记录为摘要（不含 blocks）。

**详情响应**（关键字段）

```json
{
  "id": 1,
  "userId": 2,
  "projectId": 12,
  "title": "AI 客服市场分析",
  "templateCode": "full_analysis",
  "description": "2026 Q4 市场扫描",
  "coverConfig": {"subtitle":"2026 Q4","brandLogo":"...","brandColor":"#4F46E5"},
  "blocks": [{"id":"cover","type":"cover","order":0,"config":{},"data":{}}],
  "settings": {"showDataSources":true,"showCharts":true,"showLogo":true},
  "status": "draft",
  "shareToken": null,
  "sharePermission": "view",
  "hasSharePassword": false,
  "version": 1,
  "createdAt": "2026-12-03T10:00:00",
  "updatedAt": "2026-12-03T10:00:00"
}
```

`share_password` 哈希永不返回；分享字段本阶段只读。

**删除**：将 `status` 置为 `archived`，幂等；不做物理删除。归档不改变 `version`（`version` 只统计内容编辑）。

### 6.2 模板

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/report-templates` | 登录 | 全部模板，按 id 升序 |
| GET | `/report-templates/{id}` | 登录 | 模板详情 |
| POST | `/report-templates` | 管理员 | 新建自定义模板 |
| PUT | `/report-templates/{id}` | 管理员 | 修改模板 |
| DELETE | `/report-templates/{id}` | 管理员 | 删除自定义模板 |

**创建/更新请求**

```json
{
  "code": "weekly_digest",
  "name": "周报摘要",
  "description": "每周市场变化摘要",
  "pageCount": 3,
  "defaultBlocks": [{"id":"cover","type":"cover","order":0,"config":{},"data":{}}],
  "thumbnailUrl": null,
  "isPremium": false
}
```

- `code`：新建必填，`^[a-z][a-z0-9_]{1,49}$`，全局唯一，创建后不可修改。
- `name` 必填 ≤100；`pageCount` 1–1000，默认 1；`defaultBlocks` 必填并通过与 reports 相同的 blocks 校验；`thumbnailUrl` ≤500；`isPremium` 默认 false。
- 更新为部分更新；`code` 不在更新请求中。

**删除保护**

- 内置编码 `full_analysis`、`investor_brief`、`competitor_quickview` 允许管理员修改（名称、描述、页数、默认 blocks、缩略图、付费标记），但不可删除 → `REPORT_TEMPLATE_BUILTIN_DELETE(7005)`。
- 种子使用 `INSERT IGNORE`，只补缺失行，不会覆盖管理员对内置模板的修改。
- 仍被任一报告 `template_code` 引用时不可删除 → `REPORT_TEMPLATE_IN_USE(7006)`。

## 7. 错误码（新增 7xxx）

| 码 | 名称 | 消息 |
|---|---|---|
| 7001 | REPORT_NOT_FOUND | 报告不存在 |
| 7002 | REPORT_FORBIDDEN | 无权操作该报告 |
| 7003 | REPORT_TEMPLATE_NOT_FOUND | 报告模板不存在 |
| 7004 | REPORT_TEMPLATE_CODE_EXISTS | 模板编码已存在 |
| 7005 | REPORT_TEMPLATE_BUILTIN_DELETE | 内置模板不可删除 |
| 7006 | REPORT_TEMPLATE_IN_USE | 模板仍被报告使用，无法删除 |
| 7007 | REPORT_BLOCK_INVALID | 报告内容块不合法 |

## 8. 服务行为

- `ReportServiceImpl`
  - `create`：校验项目归属 → 解析模板（如有）→ 校验 blocks → 序列化 cover/settings/blocks → 插入。
  - `list`：按 user_id 过滤，默认排除 archived。
  - `getDetail`/`update`/`archive`：先查报告并校验 `user_id`。
  - `update`：部分更新，语义见 6.1；blocks/coverConfig/settings 整体替换，`version += 1`。
- `ReportTemplateServiceImpl`
  - `list/get` 直接读。
  - `create`：编码唯一校验（先查后插，唯一索引兜底）。
  - `update`：不接收 code；`defaultBlocks` 如传入则校验。
  - `delete`：内置保护 + 引用检查后物理删除。
- Controller 负责登录/管理员校验，业务异常通过 `BusinessException` 抛出。
- 本阶段不写 `report_versions`；`version` 只是编辑计数，不做乐观锁。并发更新为最后写入者获胜。

## 9. 持久化与迁移

- 开发/全新环境：在 `backend/src/main/resources/db/init.sql` 追加四张表和种子。
- 已有数据库：新增 `backend/src/main/resources/db/migrations/2026-12-03-report-system.sql`，全部 `CREATE TABLE IF NOT EXISTS`，种子 `INSERT IGNORE`，可重复执行。
- 生产环境 `spring.sql.init` 关闭，部署时必须手动执行迁移。
- 实体中 `cover_config`、`blocks`、`settings`、`default_blocks`、`notification_channels`、`notification_targets` 均为 `String`。
- `report_templates.is_premium` 映射为 `Boolean isPremium`。

## 10. 测试

全部为 Mockito 单元测试，不启动 Spring 上下文。重点用例：

- `ReportBlockValidatorTest`：合法块；未知 type；重复 id；重复 order；负数 order；空 id；超过 200 块；超过 1 MiB；`config/data` 为 null 归一化；非法 JSON。
- `ReportServiceImplTest`：
  - 带模板创建且未传 blocks → 复制 default_blocks；
  - 显式 blocks 覆盖模板；
  - 项目不存在/不属于当前用户；
  - 模板不存在；
  - 更新 blocks 与 version 自增；
  - 归档幂等；
  - 列表默认排除 archived；
  - 详情越权。
- `ReportTemplateServiceImplTest`：编码重复；更新不修改 code；内置删除拒绝；被引用删除拒绝；正常删除。
- `ReportTemplateController` 管理员校验可在服务测试之外由手工/后续 Controller 测试覆盖；本阶段至少保证 service 层规则单测。

## 11. 文档

- `docs/02-database-schema.md`：新增四张表与关系。
- `docs/03-api-design.md`：新增报告与模板接口。
- `CLAUDE.md`：增加“报告模块（Phase 3）”约定，说明 blocks 校验、管理权限、版本/定时/分享尚未实现。

## 12. 留给后续阶段

- 版本快照写入与恢复、定时执行与通知、分享访问。
- 报告编辑器前端、渲染器、PDF 导出。
- 并发编辑乐观锁（可复用 `version`）。
- 各 block type 的 config schema 校验。
