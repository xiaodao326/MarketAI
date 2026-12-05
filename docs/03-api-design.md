# 03 — API 接口设计规范

> 状态: Phase 1 骨架 + Phase 2 多数据源 + Phase 2.1 真实连接器/自定义上传 + Phase 2.2 数据源管理界面 + Phase 3 报告/导出/分享 + 团队协作 | 最后更新: 2026-12-04

## 基础约定

| 项目 | 约定 |
|------|------|
| 路径前缀 | `/api/v1/*`（Phase 1）/ `/api/v2/datasources`（Phase 2 多数据源）/ `/api/v2/reports`、`/api/v2/share`（报告导出与分享） |
| 请求格式 | `Content-Type: application/json` |
| 认证方式 | `Authorization: Bearer <jwt_token>` |
| 日期格式 | `yyyy-MM-dd HH:mm:ss`, 时区 `Asia/Shanghai` |
| 文档访问 | `http://host:8080/swagger-ui.html` |

## 统一响应格式

```json
// com.marketai.backend.common.Result<T>
{
  "code": 0,           // 业务状态码 (int)，成功固定为 0
  "message": "success", // 状态描述 (String)
  "data": { }          // 业务数据 (T, 可能为 null)
}
```

## 错误码定义

### 标准 HTTP 状态码映射

> 业务异常统一返回 HTTP 200 + 非 0 `code`；只有 Spring Security 的未认证 / 无权限走真正的 HTTP 401 / 403。

| HTTP | code | message | 说明 |
|------|------|---------|------|
| 200 | 0 | success | 请求成功 |
| 200 | 400 | 参数错误 | 请求参数校验失败 |
| 200 | 401 | 未登录或Token已过期 | 缺少或无效 token |
| 200 | 403 | 无权限 | token 有效但权限不足 |
| 200 | 404 | 资源不存在 | 请求的资源未找到 |
| 200 | 429 | 请求过于频繁 | AI 调用限流 / 并发任务上限 |
| 200 | 500 | 服务器内部错误 | 未知异常 |

### 业务错误码 (ResultCode)

错误码按模块分段：通用 400/401/403/404/429/500；1xxx 认证、2xxx 项目、3xxx 洞察、4xxx 画像、5xxx 竞品、6xxx 数据源、7xxx 报告（7001–7007 报告/模板，7008–7014 导出与分享，7015–7019 报告批注）、8xxx 团队协作与看板（8001–8013 团队，8014–8015 看板）。

```java
// com.marketai.backend.common.ResultCode
SUCCESS(0, "success"),

// 通用错误
PARAM_ERROR(400, "参数错误"),
UNAUTHORIZED(401, "未登录或Token已过期"),
FORBIDDEN(403, "无权限"),
NOT_FOUND(404, "资源不存在"),
INTERNAL_ERROR(500, "服务器内部错误"),

// 认证模块 1xxx
EMAIL_EXISTS(1001, "邮箱已被注册"),
INVALID_EMAIL(1002, "邮箱格式不正确"),
INVALID_PASSWORD(1003, "密码长度至少8位"),
INVALID_NICKNAME(1004, "昵称长度2-20个字符"),
AUTH_FAILED(1005, "账号或密码错误"),
TOKEN_INVALID(1006, "Token无效或已过期"),

// 项目模块 2xxx
PROJECT_NOT_FOUND(2001, "项目不存在"),
PROJECT_FORBIDDEN(2002, "无权操作该项目"),
KEYWORD_LIMIT(2003, "项目关键词总数不能超过20个"),

// 洞察分析模块 3xxx / 用户画像模块 4xxx / 竞品分析模块 5xxx 见 ResultCode
// 数据源模块 6xxx 见「多数据源管理 (/api/v2/datasources)」小节
// 报告模块 7xxx 见「报告与模板」小节
```

## 接口列表 (Phase 1)

### 认证 (`/api/v1/auth`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/register` | 否 | 用户注册 |
| POST | `/login` | 否 | 用户登录 |
| POST | `/logout` | 是 | 退出登录 |
| GET | `/me` | 是 | 获取当前用户信息 |
| PUT | `/profile` | 是 | 更新个人信息 |

### 项目 (`/api/v1/projects`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/` | 是 | 创建项目 |
| GET | `/` | 是 | 项目列表 (分页) |
| GET | `/{id}` | 是 | 项目详情 |
| PUT | `/{id}` | 是 | 更新项目 |
| DELETE | `/{id}` | 是 | 归档项目 |
| POST | `/{id}/keywords` | 是 | 追加关键词 |
| DELETE | `/{id}/keywords/{keyword}` | 是 | 移除关键词 |

#### 创建 / 更新项目

`POST /api/v1/projects` 请求体：

```json
{
  "name": "智能客服市场分析",
  "description": "分析国内智能客服 SaaS 市场规模与机会",
  "industry": "SaaS",
  "targetMarket": "中国",
  "keywords": ["智能客服", "AI客服"],
  "competitors": ["Zendesk", "Intercom"],
  "competitorApps": [
    { "name": "微信", "appId": "414478124" },
    { "name": "钉钉", "appId": "930531148" }
  ]
}
```

`PUT /api/v1/projects/{id}` 的字段与创建一致，均为可选；传入 `competitorApps` 时整体替换。`competitorApps` 最多 20 个，`appId` 必须是 6–12 位数字，`name` 非空且不超过 100 字符；按 `appId` 和 `name` 去重（保留第一个），因为 `name` 会作为 App Store 采集的 `keyword`。

响应 `data` 为完整项目对象（与详情接口一致）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 123,
    "userId": 1,
    "name": "智能客服市场分析",
    "description": "分析国内智能客服 SaaS 市场规模与机会",
    "industry": "SaaS",
    "targetMarket": "中国",
    "keywords": ["智能客服", "AI客服"],
    "competitors": ["Zendesk", "Intercom"],
    "competitorApps": [
      { "name": "微信", "appId": "414478124" },
      { "name": "钉钉", "appId": "930531148" }
    ],
    "status": 0,
    "createdAt": "2026-12-02 10:00:00",
    "updatedAt": "2026-12-02 10:00:00"
  }
}
```

### 仪表盘 (`/api/v1/dashboard`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| GET | `/{projectId}/metrics` | 是 | 核心指标卡 |
| GET | `/{projectId}/trend` | 是 | 时序趋势数据 |
| GET | `/{projectId}/keywords/top` | 是 | 热门关键词排行 |
| GET | `/{projectId}/anomalies` | 是 | 市场异动事件流 |

### AI 洞察 (`/api/v1/insights`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/` | 是 | 创建分析任务 (异步) |
| GET | `/tasks/{taskId}` | 是 | 查询任务状态 |
| GET | `/{reportId}` | 是 | 获取完整报告 |
| GET | `/project/{projectId}` | 是 | 项目历史报告列表 |

### 竞品分析 (`/api/v1/competitors`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/analyze` | 是 | 触发竞品分析 (异步) |
| GET | `/tasks/{taskId}` | 是 | 查询任务状态 |
| GET | `/project/{projectId}` | 是 | 项目下所有竞品 |
| GET | `/{id}` | 是 | 单个竞品详情 |
| PUT | `/{id}` | 是 | 更新竞品信息 |
| GET | `/project/{projectId}/matrix` | 是 | 功能对比矩阵 |
| GET | `/project/{projectId}/insights` | 是 | 差异化建议 |

### 用户画像 (`/api/v1/personas`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/generate` | 是 | 触发 AI 生成 (异步) |
| GET | `/tasks/{taskId}` | 是 | 查询任务状态 |
| GET | `/project/{projectId}` | 是 | 项目全部画像 |
| GET | `/{id}` | 是 | 单个画像 |
| POST | `/` | 是 | 手动创建画像 |
| PUT | `/{id}` | 是 | 更新画像 |
| DELETE | `/{id}` | 是 | 删除画像 |

### 数据采集 (`/api/v1/datasource`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/collect/{projectId}` | 是 | 手动触发采集 |
| GET | `/status` | 是 | 数据源健康状态 |

### 多数据源管理 (`/api/v2/datasources`) — Phase 2

基础路径 `/api/v2/datasources`，统一返回 `Result<T>`。管理员判定沿用 `marketai.admin.emails`（逗号分隔邮箱，区分大小写），并通过登录/`/me` 响应中的 `isAdmin` 下发给前端；非管理员访问管理接口返回 `403`（HTTP 200 + `code=403`）。`GET /` 与 `GET /stats` 仅管理员可用，`GET /my` 保持登录用户可用，`GET /sync-logs` 为管理员看全部、普通用户只看自己项目。

`syncIntervalHours` 合法范围 **0–168**；`0` 表示**仅手动**同步（调度器跳过，`enabled` 仍为 `true`，`POST /{code}/sync` 仍可用）。

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| GET | `/` | 管理员 | 所有数据源及状态，`config` 已脱敏 |
| GET | `/my` | 登录用户 | 当前用户视角的数据源配置与有效启用状态 |
| PUT | `/{code}/config` | 管理员 | 更新全局配置与同步间隔（0–168 小时；0 表示仅手动） |
| PUT | `/{code}/my` | 登录用户 | 新增/更新当前用户配置 |
| POST | `/{code}/test` | 管理员 | 用全局配置测试连通性，返回健康状态与耗时 |
| POST | `/{code}/enable` | 管理员 | 启用/禁用；无连接器时禁止启用 |
| POST | `/{code}/sync?projectId=` | 登录用户 / 管理员 | 带 `projectId` 校验项目归属；不带时仅管理员可全量同步 |
| GET | `/sync-logs` | 登录用户 / 管理员 | 分页日志；管理员看全部，普通用户只看自己项目的 |
| GET | `/stats?days=7` | 管理员 | 统计今日同步、近 N 天成功率与平均可信度、异常源 |

#### 请求 / 响应示例

更新全局配置：

```http
PUT /api/v2/datasources/weibo/config
Content-Type: application/json

{
  "config": { "base_url": "https://...", "api_key": "sk-..." },
  "syncIntervalHours": 6
}
```

`config` 中的敏感字段（`api_key` / `access_key` / `secret` / `token` / `password`）加密存储，响应一律脱敏（保留前 4 位 + `****`）。

`base_url` 统一填写 **origin**（`scheme://host`，例如 `https://weibo.com`、`https://www.zhihu.com`、`https://itunes.apple.com`），不要带具体接口路径，连接器会自行拼接固定路径。

微博与知乎的 robots.txt 默认禁止热榜/AJAX 路径。`respect_robots_txt` 为 `true`（默认）时，连接器按合规要求返回空列表且健康检查判为不健康；只有管理员显式将其设为 `false` 才会真实抓取，相关合规责任由部署方承担。即使关闭 robots 检查，接口仍可能因 403/Cookie 要求而返回空，这属于正常的降级结果。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 2,
    "code": "weibo",
    "name": "微博热搜",
    "category": "social",
    "enabled": true,
    "syncIntervalHours": 6,
    "status": "healthy",
    "lastHealthCheckAt": "2026-12-01 10:00:00",
    "lastSyncAt": "2026-12-01 09:30:00",
    "config": { "base_url": "https://...", "api_key": "sk-a****" },
    "connectorAvailable": true
  }
}
```

更新当前用户配置：

```http
PUT /api/v2/datasources/weibo/my
{
  "enabled": true,
  "customConfig": { "api_key": "sk-用户自己的 Key" }
}
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "code": "weibo",
    "name": "微博热搜",
    "category": "social",
    "enabled": true,
    "userEnabled": true,
    "hasCustomConfig": true,
    "customConfig": { "api_key": "sk-****" },
    "effectiveEnabled": true
  }
}
```

启用 / 禁用（无连接器启用时返回 `6002`）：

```http
POST /api/v2/datasources/weibo/enable
{ "enabled": true }
```

连通性测试：

```json
{
  "code": 0,
  "message": "success",
  "data": { "healthy": true, "latencyMs": 132, "message": "数据源连接正常" }
}
```

手动同步（返回 `data` 为提示文本；异步执行）：

```http
POST /api/v2/datasources/weibo/sync?projectId=123
```

```json
{ "code": 0, "message": "success", "data": "同步任务已触发" }
```

同步日志分页（`sourceId` / `projectId` / `status` 均可选，`status` 取值 `success` / `failed` / `partial`）：

```http
GET /api/v2/datasources/sync-logs?page=1&size=20&sourceId=1&status=failed
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [
      {
        "id": 1,
        "sourceId": 1,
        "sourceCode": "weibo",
        "projectId": 123,
        "syncType": "manual",
        "status": "success",
        "recordsCount": 12,
        "errorMessage": null,
        "durationMs": 850,
        "startedAt": "2026-12-01 09:30:00",
        "completedAt": "2026-12-01 09:30:01"
      }
    ],
    "total": 1,
    "page": 1,
    "size": 20,
    "pages": 1
  }
}
```

统计（`days` 合法范围 1–365，越界返回 `400`）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "enabledSourceCount": 2,
    "errorSourceCount": 0,
    "today": { "syncs": 12, "success": 10, "failed": 2, "records": 1580 },
    "last7Days": { "successRate": 0.83, "records": 1234, "avgConfidence": 0.91 },
    "sources": [
      { "code": "baidu_index", "status": "healthy", "lastSyncAt": "2026-12-01 09:00:00", "todaySyncs": 6, "todayRecords": 720, "avgConfidence": 0.60 }
    ]
  }
}
```

`today.records` 为今日全部同步日志的 `recordsCount` 之和；`sources[].todayRecords` 为对应数据源今日 `recordsCount` 之和。

#### 数据源错误码 (6xxx)

| 码 | 含义 |
|---|---|
| 6001 | 数据源不存在 |
| 6002 | 该数据源连接器尚未实现 |
| 6003 | 数据源配置不合法 |
| 6004 | 该数据源正在同步中 |
| 6005 | 数据源配置加解密失败 |
| 6006 | 数据源已禁用 |

带 `projectId` 的同步接口还会返回：项目不存在 `2001`、项目不属于当前团队 `8002`、角色低于 editor `8004`。

#### 自定义数据上传 (`/api/v2/datasources/custom`)

上传 CSV / Excel / JSON，并按列映射把数值导入指定项目的 `trend_data`（`source=custom_upload`、`metric_type=custom_metric`、`confidence=1.00`）。两个接口均为 `multipart/form-data`，需要登录；`/upload` 还要求项目属于当前团队且当前角色为 editor/admin。管理员从 `/settings/datasources` 上传向导选择项目时，只会加载当前团队的非归档项目（`projectApi.list` 已按团队过滤；草稿 `status=0` + 活跃 `status=1`，排除归档 `status=2`），上传时后端仍会校验 editor 角色。

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| POST | `/parse` | 登录用户（需团队上下文） | 解析文件，返回列名、前 10 行预览与总行数，不写库 |
| POST | `/upload` | 团队 editor/admin | 按 `columnMapping` 导入数据，返回导入统计与错误明细 |

限制：

- 文件最大 **10MB**（multipart `max-file-size: 10MB`、`max-request-size: 12MB`）。超过限制的请求会在进入 Controller 前由 Spring multipart 拦截，`GlobalExceptionHandler` 将其转换为 HTTP 200 + `code=6003`；Service 内还有一次 10MB 校验，用于非标准 multipart 配置（绕过 Spring multipart 限制）的场景。
- 列数最多 **200**（CSV/Excel 表头列数或 JSON 首个对象的键数），超过返回 `6003`。
- 缺少必需的 multipart 部件（如 `file`）返回 `400`。
- 数据行最多 **50,000** 行（不含表头）。
- 支持扩展名 `.csv`、`.xlsx`、`.xls`、`.json`；其他格式返回 `6003`。
- `keyword` 非空且长度 1–100；`value` 必须可解析为 `BigDecimal`，四舍五入到两位小数后绝对值 < `10^13`；`date` 支持 `yyyy-MM-dd`、`yyyy/MM/dd`、`yyyy/M/d`、`yyyy-MM-dd HH:mm:ss`（严格解析，2 月 30 日等非法日历日期按非法行处理）。
- 去重由 `uk_trend_data` 完成，其中 `keyword` 只取前 **50** 个字符（`keyword(50)`）。超过 50 字符且前缀相同的关键词会被当作重复行由 `INSERT IGNORE` 跳过；需要区分时请把差异放在前 50 字符内。
- 解析在内存中完成，不额外写入临时文件（Spring multipart 自身可能使用临时文件）；不执行公式或宏。

解析预览：

```http
POST /api/v2/datasources/custom/parse
Content-Type: multipart/form-data

file=@data.csv
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "fileType": "csv",
    "columns": ["keyword", "value", "date"],
    "preview": [
      { "keyword": "AI客服", "value": "120", "date": "2026-12-01" }
    ],
    "totalRows": 100
  }
}
```

导入数据：

```http
POST /api/v2/datasources/custom/upload
Content-Type: multipart/form-data

file=@data.csv
projectId=123
columnMapping={"keyword":"关键词","value":"数值","date":"日期"}
```

`columnMapping` 是 JSON 字符串，必须包含 `keyword` / `value` / `date` 三个键，值为文件表头中的列名，且这三列必须存在；缺失或列名不存在返回 `6003`。

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "totalRows": 100,
    "importedRows": 95,
    "skippedRows": 3,
    "invalidRows": 2,
    "errors": [
      { "row": 12, "message": "value 不是有效数字或超出范围" }
    ]
  }
}
```

- `invalidRows`：校验失败（keyword/value/date 非法）的行数，完整统计。
- `errors`：校验错误明细，`row` 为解析后非空数据行的序号（从 1 开始，表头不计；CSV/Excel 的空行会被跳过，因此不等同于物理文件行号），最多保留前 100 条。
- `skippedRows = totalRows - importedRows - invalidRows`，即被唯一索引 `uk_trend_data` 忽略的重复行。
- 非法行不会阻断整批导入；重复行由 `INSERT IGNORE` 静默跳过。

上传完成（解析与列映射通过后）会写入一条 `data_sync_logs`：`source=custom_upload`、`sync_type=manual`、`recordsCount=importedRows`，状态为 `success`（全部导入）/ `partial`（部分导入）/ `failed`（未导入任何行）。该日志会进入今日数据量、统计与 `/ws/sync-logs` 实时推送；解析或列映射阶段失败时不写日志，直接返回 `6003`。

上传相关错误码：

| 码 | 含义 |
|---|---|
| 2001 | 项目不存在 |
| 8002 | 项目不属于当前团队 |
| 8004 | 当前团队角色无权执行上传（低于 editor） |
| 6001 | 数据源不存在（`custom_upload` 数据源行未初始化） |
| 6003 | 参数或文件不合法（格式不支持、超过 10MB、超过 50,000 行、超过 200 列、`columnMapping` 缺失或列不存在等） |

未登录/未认证：Spring Security 默认入口可能返回 HTTP `401` 或 `403`（不是 HTTP 200 + 业务码），具体取决于请求入口；业务错误仍按 HTTP 200 + `code` 返回。

#### WebSocket 同步进度

端点：`/ws/datasource-sync?token=<JWT>`。握手校验 JWT 签名、Redis 中的 token 一致性及用户状态，向已认证连接广播同步进度：

```json
{
  "type": "sync_progress",
  "sourceCode": "weibo",
  "projectId": 123,
  "keyword": null,
  "processed": 3,
  "total": 12,
  "status": "running",
  "message": null,
  "timestamp": "2026-12-01T10:00:00"
}
```

- `processed` / `total` 的单位是**项目**，不是关键词；采集器按项目调用连接器。
- `keyword` 始终为 `null`（连接器在内部匹配项目关键词，不再逐关键词上报）。
- 源级聚合事件（`sync_started` / `sync_completed` / `sync_failed`）广播给所有已认证连接，`projectId` 为 `null`，`message` 只包含通用计数；项目级进度事件推送给项目所属团队的 active 成员，`projectId` 为具体项目。

事件类型：`sync_started` / `sync_progress` / `sync_completed` / `sync_failed`。受浏览器 WebSocket API 限制，token 通过查询串传递，可能进入访问日志。

#### WebSocket 实时同步日志

端点：`/ws/sync-logs?token=<JWT>`，**仅管理员连接会收到消息**；普通用户即使握手成功也不会被推送，避免租户信息泄露。握手同样校验 JWT 签名、Redis 中的 token 一致性与用户状态。

每条 `data_sync_logs` 落库后推送一条 JSON（字段与 `SyncLogMessage` 一致）：

```json
{
  "id": 101,
  "sourceId": 3,
  "sourceCode": "weibo",
  "sourceName": "微博热搜",
  "projectId": 12,
  "syncType": "scheduled",
  "status": "success",
  "recordsCount": 14,
  "errorMessage": null,
  "durationMs": 820,
  "startedAt": "2026-12-03T10:00:00",
  "completedAt": "2026-12-03T10:00:01"
}
```

- 所有时间字段为 ISO-8601 格式（`yyyy-MM-ddTHH:mm:ss`）。
- `syncType` 取值 `scheduled` / `manual`；`status` 取值 `success` / `failed` / `partial`；`projectId` 为 `null` 表示全量同步。
- 仅负责增量推送，不持久化/回放；页面首次加载仍通过 `GET /sync-logs` 拉取最近日志。
- 前端页面 `/settings/datasources`（路由 `datasource-settings`，`requiresAdmin`）使用 `@vueuse/core` 的 `useWebSocket` 连接，断线自动重连；非管理员访问会被重定向且侧边栏不显示入口。

### LLM (`/api/v1/llm`)

| 方法 | 路径 | 认证 | 说明 |
|------|------|------|------|
| POST | `/chat` | 是+管理员 | AI 对话测试 |
| GET | `/usage` | 是 | Token 消耗查询 |
| POST | `/switch` | 是+管理员 | 切换 LLM 提供商 |
| GET | `/providers` | 是 | 可用 Provider 列表 |

### 报告与模板 (`/api/v1/reports`、`/api/v1/report-templates`) — Phase 3

基础路径 `/api/v1/reports` 与 `/api/v1/report-templates`，统一返回 `Result<T>`，成功 `code=0`。报告接口按**当前团队**隔离（`reports.team_id`），角色要求见「团队协作」；模板读接口要求登录，写接口要求全局管理员（`marketai.admin.emails`，非管理员返回 `403`）。

#### 报告接口

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| POST | `/reports` | 团队 editor/admin | 创建报告，可套用模板；项目必须属于当前团队 |
| GET | `/reports` | 团队成员 | 当前团队报告分页列表 |
| GET | `/reports/{id}` | 团队成员 | 报告详情 |
| PUT | `/reports/{id}` | 团队 editor/admin | 部分更新 |
| DELETE | `/reports/{id}` | 团队 editor/admin | 归档报告（`status=archived`） |

**创建请求**

```json
{
  "projectId": 12,
  "title": "AI 客服市场分析",
  "templateCode": "full_analysis",
  "description": "2026 Q4 市场扫描",
  "coverConfig": { "subtitle": "2026 Q4", "brandLogo": "https://example.com/logo.png", "brandColor": "#4F46E5" },
  "settings": { "showDataSources": true, "showCharts": true, "showLogo": true },
  "status": "draft",
  "blocks": null
}
```

- `projectId`、`title` 必填，`title` ≤ 200；项目不存在返回 `2001`，不属于当前团队返回 `8002`，角色低于 editor 返回 `8004`。
- `templateCode` 可空；非空时必须存在，否则 `7003`。
- `blocks` 为 `null`/缺省且指定了模板时，复制模板的 `defaultBlocks`；显式传 `[]` 则不复制。
- `status` 缺省 `draft`，只允许 `draft` / `published` / `archived`；创建后 `version=1`。

**更新语义（部分更新）**

- `projectId` 不可修改：请求体不包含该字段，即使出现也被忽略。
- `title`：传入时不能为空白，否则 `400`。
- `description`：缺省/null 不修改；空字符串表示清空。
- `templateCode`：缺省/null 不修改；空字符串表示移除模板；其他值必须存在（否则 `7003`）。修改模板不会自动改写已有 blocks。
- `coverConfig`：缺省/null 不修改；传对象则整体替换，未提供的子字段为 null。
- `settings`：缺省/null 不修改；传对象则按默认值补齐缺失布尔项后整体替换（`{}` 等价于全默认）。
- `blocks`：缺省/null 不修改；传数组则整体替换，`[]` 清空。
- `status`：缺省/null 不修改。
- 每次成功更新 `version += 1`；**归档不改变 `version`**。无乐观锁，并发更新为最后写入者获胜。
- `updated_at` 完全由数据库 `ON UPDATE CURRENT_TIMESTAMP` 维护（实体 `updateStrategy=NEVER`），不依赖 JVM 时区。

**列表**

`GET /api/v1/reports?page=1&size=12&projectId=&status=&keyword=&templateCode=`

- 默认排除 `archived`；显式传 `status` 时按该状态过滤。
- `keyword` 模糊匹配 title/description；`size` 限制 1–100，默认 12；按 `updated_at DESC`。
- 返回 `records/total/page/size/pages`，记录为摘要（不含 blocks）。

**详情响应（关键字段）**

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 1,
    "userId": 2,
    "projectId": 12,
    "title": "AI 客服市场分析",
    "templateCode": "full_analysis",
    "description": "2026 Q4 市场扫描",
    "coverConfig": { "subtitle": "2026 Q4", "brandLogo": "...", "brandColor": "#4F46E5" },
    "blocks": [{ "id": "cover", "type": "cover", "order": 0, "config": {}, "data": {} }],
    "settings": { "showDataSources": true, "showCharts": true, "showLogo": true },
    "status": "draft",
    "sharePermission": "view",
    "hasSharePassword": false,
    "version": 1,
    "createdAt": "2026-12-03T10:00:00",
    "updatedAt": "2026-12-03T10:00:00"
  }
}
```

`share_password` 哈希**永不返回**，只通过 `hasSharePassword` 表示是否设置；分享链接通过 `/api/v2/reports/{id}/share` 管理（见「报告导出与分享」）。全局 `spring.jackson.default-property-inclusion: non_null` 会省略值为 null 的字段，因此未设置分享 token 时响应中不会出现 `"shareToken": null`。

**blocks 合约**

```json
{ "id": "block_uuid_1", "type": "cover", "order": 0, "config": {}, "data": {} }
```

- 最多 **200** 个块，序列化后 UTF-8 最大 **1 MiB**；`id` 非空 ≤ 64 字符且唯一，`order` ≥ 0 且唯一。
- `type` 限定 13 种：`cover,score,trend_chart,bar_chart,pie_chart,radar,table,persona,pain_points,opportunity_grid,ai_insight,rich_text,page_break`。
- `config`/`data` 必须是对象，`null` 归一化为 `{}`；不校验各 type 的 config 内部结构。
- 校验失败统一返回 `7007`，消息指出第几个块/哪个字段。

**删除**：`DELETE /reports/{id}` 将 `status` 置为 `archived`，幂等，不做物理删除。

#### 模板接口

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| GET | `/report-templates` | 登录用户 | 全部模板，按 id 升序 |
| GET | `/report-templates/{id}` | 登录用户 | 模板详情 |
| POST | `/report-templates` | 管理员 | 新建自定义模板 |
| PUT | `/report-templates/{id}` | 管理员 | 修改模板（`code` 不可修改） |
| DELETE | `/report-templates/{id}` | 管理员 | 删除自定义模板 |

创建/更新请求：

```json
{
  "code": "weekly_digest",
  "name": "周报摘要",
  "description": "每周市场变化摘要",
  "pageCount": 3,
  "defaultBlocks": [{ "id": "cover", "type": "cover", "order": 0, "config": {}, "data": {} }],
  "thumbnailUrl": null,
  "isPremium": false
}
```

- `code`：新建必填，`^[a-z][a-z0-9_]{1,49}$`，全局唯一（重复返回 `7004`），创建后不可修改。
- `name` 创建时必填 ≤ 100，两端空白会被 trim；`pageCount` 1–1000，默认 1；`defaultBlocks` **仅在创建时必填**（更新时可省略，传入则整体替换）并通过与报告相同的 blocks 校验；`thumbnailUrl` ≤ 500；`isPremium` 默认 false。
- 更新为部分更新，请求体不包含 `code`；`name` 传入时同样会 trim，空白名称返回 `400`。
- 内置编码 `full_analysis`、`investor_brief`、`competitor_quickview` 允许修改，但不可删除（`7005`）。
- 仍被任一报告 `templateCode` 引用时不可删除（`7006`）。
- 模板不存在（读/改/删）返回 `7003`。

#### 报告错误码 (7xxx)

| 码 | 含义 |
|---|---|
| 7001 | 报告不存在 |
| 7002 | 无权操作该报告（保留码；团队化后跨团队资源返回 `8002`） |
| 7003 | 报告模板不存在 |
| 7004 | 模板编码已存在 |
| 7005 | 内置模板不可删除 |
| 7006 | 模板仍被报告使用，无法删除 |
| 7007 | 报告内容块不合法 |

创建报告时还会返回：项目不存在 `2001`、项目不属于当前团队 `8002`、角色低于 editor `8004`。

### 报告导出与分享 (`/api/v2/reports`、`/api/v2/share`) — Phase 3

报告导出 3 个 HTTP 接口、分享 5 个 HTTP 接口，另有 1 个导出进度 WebSocket。导出为读取型操作，团队 viewer 及以上角色可用；分享的创建/更新/关闭需要团队 editor/admin；公开路径只有 `/api/v2/share/**` 与 `/api/v2/reports/exports/*/download`，其余仍需 JWT。统一返回 `Result<T>`，成功 `code=0`。

| 方法 | 路径 | 权限 | 说明 |
|------|------|------|------|
| POST | `/api/v2/reports/{id}/export` | 团队 viewer+ | 创建异步导出任务（pdf/ppt/excel） |
| GET | `/api/v2/reports/{id}/exports/{taskId}` | 导出任务所有者 | 查询导出任务状态（轮询兜底） |
| GET | `/api/v2/reports/exports/{token}/download` | 公开（下载 token） | 下载已完成的导出文件 |
| POST | `/api/v2/reports/{id}/share` | 团队 editor/admin | 创建分享；已分享时返回现有设置 |
| PUT | `/api/v2/reports/{id}/share` | 团队 editor/admin | 更新分享密码/权限 |
| DELETE | `/api/v2/reports/{id}/share` | 团队 editor/admin | 关闭分享（清空 token 与密码） |
| GET | `/api/v2/reports/{id}/share/access-logs` | 团队 viewer+ | 分页查询分享访问日志 |
| GET | `/api/v2/share/{token}` | 公开 | 渲染只读分享报告，密码经 `X-Share-Password` 传入 |

#### 创建导出任务

```http
POST /api/v2/reports/12/export
Content-Type: application/json

{
  "format": "pdf",
  "options": {
    "showDataSources": true,
    "showCharts": true,
    "showLogo": true,
    "includeRawAppendix": false
  }
}
```

- `format` 必填，仅 `pdf` / `ppt` / `excel`，其他值返回 `7014`；`options` 可省略。
- `options` 中**显式非 null** 的字段覆盖报告 `settings`；缺省字段回退报告设置；`includeRawAppendix` 默认 `false`。
- 创建任务时对报告做快照（`projectId/title/description/coverConfig/settings/blocks/version`），worker 只读快照；导出期间的编辑不影响正在生成的文件。前端应在 POST 前先保存报告（`saveNow()`），保存失败不创建任务。
- 报告不存在返回 `7001`，不属于当前团队返回 `8002`，角色低于 viewer 返回 `8004`；归档报告仍允许团队成员导出。
- 接口立即返回 `pending`，文件生成在虚拟线程中异步执行：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "taskId": 12,
    "format": "pdf",
    "status": "pending",
    "progress": 0,
    "expiresAt": "2026-12-11T10:00:00",
    "createdAt": "2026-12-04T10:00:00"
  }
}
```

`ExportTaskVO` 字段：`taskId`、`format`、`status`、`progress`、`fileName`、`downloadUrl`、`error`、`expiresAt`、`createdAt`、`completedAt`。`downloadUrl` 仅在 `completed` 时返回，`error` 仅在 `failed` 时返回。

#### 任务状态与下载

任务流程：`pending` → `running`（10）→ 渲染（30）→ 导出（60，导出器回调映射到 60–90）→ 写盘（90）→ `completed`（100）；异常置 `failed` 并写 `errorMessage`，`progress` 会持续落库。服务重启时，内存中无法继续的 `pending`/`running` 任务统一标记为 `failed`（提示重新导出）。

```http
GET /api/v2/reports/12/exports/12
```

- 仅任务所有者可查，且任务必须属于路径中的报告；否则返回 `7011`。
- 任务与文件默认保留 **7 天**，每天 03:00 清理过期任务并删除文件。

下载接口：

```http
GET /api/v2/reports/exports/{downloadToken}/download
```

- `downloadToken` 为 32 字节 `SecureRandom` 的 Base64 URL 编码（43 字符），**7 天有效但不是一次性**；浏览器重试、重复点击、WS 重连后均可再次下载。
- 仅 `completed` 且未过期、文件存在时可下载；任务不存在/未完成返回 `7011`，过期返回 `7012`，文件缺失返回 `7013`。
- 响应 `Content-Type: application/octet-stream`、`Cache-Control: no-store`，文件名使用 RFC 5987：`Content-Disposition: attachment; filename*=UTF-8''...`（中文按 UTF-8 URL 编码，空格为 `%20`）。
- 服务端实际路径固定为 `{storageDir}/{taskId}.{ext}`，文件名 `{清洗后的标题}_{yyyyMMdd}.{ext}`，不拼接用户输入。

#### 导出进度 WebSocket

端点：`/ws/report-export?token=<JWT>`。握手校验 JWT 签名、Redis 中的 token 一致性与用户状态，失败直接拒绝；进度只推送给任务所有者，不跨用户广播。消息为 JSON 文本：

```json
{
  "taskId": 12,
  "status": "completed",
  "progress": 100,
  "fileName": "市场分析_20261204.pdf",
  "downloadUrl": "/api/v2/reports/exports/{downloadToken}/download",
  "error": null
}
```

前端通过 `useReportExport` 同时使用 WebSocket 与每 3 秒轮询 `GET .../exports/{taskId}` 兜底；任务完成后停止轮询，组件卸载时关闭连接。WS 消息缺失的字段沿用本地已有值，避免覆盖 `format` 等信息。

#### 分享管理

创建请求（`permission` 仅支持 `view`，`password` 可选）：

```http
POST /api/v2/reports/12/share
{ "permission": "view", "password": "optional" }
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "shareUrl": "https://your-domain.com/share/AbCd...",
    "token": "AbCd...",
    "permission": "view",
    "hasPassword": true
  }
}
```

- `shareUrl = marketai.share.base-url + /share/{token}`；生产必须通过 `MARKETAI_SHARE_BASE_URL` 配置实际域名。
- `permission` 非 `view`（`comment`/`edit`）返回 `400`；本阶段固定只读。
- 已分享时 POST 直接返回现有设置，不重复生成 token；设置变更走 PUT。
- token 为 32 字节随机值 Base64 URL 无填充（43 字符），唯一索引冲突时最多重试 3 次。
- 密码规则：trim 后 4–64 个字符，纯空白或超长返回 `400`；使用 BCrypt 存储，响应只返回 `hasPassword`。
- 归档报告不允许创建/更新分享，返回 `7008`。

更新语义（PUT）：

- `permission` 为 null/空白时保持；非 `view` 返回 `400`。
- `password` 为 null 时保持；空字符串清除密码；非空字符串替换为新 BCrypt 哈希。
- 未分享或报告已归档返回 `7008`。

关闭分享（DELETE）幂等：清空 `share_token`、`share_password`，`share_permission` 回到 `view`。报告归档时也会自动清空分享设置，旧链接随即返回 `7008`。

访问日志：

```http
GET /api/v2/reports/12/share/access-logs?page=1&size=10
```

`page` 默认 1，`size` 默认 10、最大 100；返回 `records/total/page/size/pages`，记录字段为 `id`、`ip`、`userAgent`、`referer`、`status`、`createdAt`，按 `createdAt DESC`。`status` 取值 `success` / `password_required` / `password_invalid`。团队 viewer 及以上角色可查看（不存在 `7001`、不属于当前团队 `8002`）。

#### 公开分享访问

```http
GET /api/v2/share/{token}
X-Share-Password: optional
```

- 返回 `ShareRenderVO`：`id/title/description/coverConfig/settings/blocks/permission/version/createdAt/updatedAt/watermark`；不返回 `userId`、分享 token、密码哈希或其他归属/编辑字段。
- `blocks[].data` 由服务端按真实项目数据解析；数据为空时返回空数组/空对象，不伪造示例数据。`settings.showCharts=false` 时不渲染图表类 block，`showLogo=false` 时不渲染封面 Logo。
- token 不存在、已关闭或报告已归档统一返回 `7008`（不泄露报告是否存在），且**未知 token 不写访问日志**。
- 需要密码但缺少 `X-Share-Password`：返回 `7009`，记录 `password_required` 日志，但不计入失败次数。
- 密码错误：返回 `7010`，记录 `password_invalid` 日志并计数；同一 `token + IP` 在 15 分钟内错误达到 10 次后返回 `429`（HTTP 200 + `code=429`）。密码正确会清零失败计数并记录 `success` 日志。
- 响应带 `Cache-Control: no-store`，避免代理缓存带密码保护的报告。
- 客户端 IP 解析顺序：`X-Real-IP` → `X-Forwarded-For` 最后一跳（可信代理追加的地址）→ `remoteAddr`；截断到 45 字符。**不要直接暴露后端 8080**，否则客户端可伪造请求头绕过按 IP 限流。

#### 导出与分享错误码 (7008–7014)

| 码 | 名称 | 消息 |
|---|---|---|
| 7008 | `SHARE_NOT_FOUND` | 分享链接不存在或已关闭 |
| 7009 | `SHARE_PASSWORD_REQUIRED` | 该分享需要密码 |
| 7010 | `SHARE_PASSWORD_INVALID` | 分享密码错误 |
| 7011 | `EXPORT_TASK_NOT_FOUND` | 导出任务不存在 |
| 7012 | `EXPORT_DOWNLOAD_EXPIRED` | 下载链接已过期 |
| 7013 | `EXPORT_GENERATION_FAILED` | 报告导出失败 |
| 7014 | `EXPORT_FORMAT_INVALID` | 不支持的导出格式 |

分享/导出接口还会返回报告模块错误码：报告不存在 `7001`；跨团队访问返回团队错误码 `8002`，角色不足返回 `8004`。

> 版本快照（`report_versions`）与定时生成（`report_schedules`）仍**仅建表/保留字段，尚无 HTTP 接口**。

## 团队协作 (`/api/v2/teams`、`/api/v2/invitations`)

基础路径 `/api/v2/teams` 与 `/api/v2/invitations`，统一返回 `Result<T>`，成功 `code=0`。项目、报告、Dashboard、洞察、画像、竞品、分析任务、报告导出/分享均按**当前团队**隔离；`projects.user_id` / `reports.user_id` 仅保留为创建者审计字段。

### 团队上下文（`X-Team-Id`）

- 前端在所有 `/api/v1`、`/api/v2` 资源请求上附加 `X-Team-Id: <teamId>`。
- 后端 `TeamSecurityFilter`（位于 `JwtAuthenticationFilter` 之后）解析顺序：`X-Team-Id` → Redis `active_team:{userId}` → 用户首个 active 团队；Header 存在但不是该团队 active 成员时**不回退**，直接 `8002`。
- 团队鉴权失败统一返回 HTTP 200 + `Result.fail(8xxx, ...)`，不写真实 403，避免前端把 403 当作登录失效清除 token；只有 Spring Security 的未认证仍走 HTTP 401。
- 无任何 active 团队成员关系返回 `8010`；资源 `team_id` 与当前上下文不一致返回 `8002`；资源不存在仍返回 `2001` / `7001`。由于「不存在」返回 `2001`/`7001`、「属于其他团队」返回 `8002`，调用方可以区分两者，因此 **`8002` 并不用于隐藏资源是否存在**。
- 团队路径 `/api/v2/teams/{id}/**` 直接按路径 teamId 校验 active 成员并写入上下文；`POST /teams/{id}/switch`、创建团队、接受邀请会把激活团队写入 Redis。
- 公开/非团队路径跳过过滤器：`/api/v1/auth/**`、`/api/v2/invitations/**`、`/api/v2/share/**`、`/api/v2/reports/exports/*/download`、`/api/v1/llm/**`、Swagger/Actuator/WS，以及数据源管理中不触达项目的全局/用户级接口。

### 角色与能力矩阵

角色层级 `admin > editor > viewer`；`@RequireRole` AOP 与 `TeamAccessService` 双重校验，后端为最终权威。

| 操作 | viewer | editor | admin |
|---|---|---|---|
| 查看项目/报告/Dashboard/洞察/画像/竞品/任务状态 | ✅ | ✅ | ✅ |
| 创建/编辑项目、追加/移除关键词 | ❌ | ✅ | ✅ |
| 删除/归档项目 | ❌ | ❌ | ✅ |
| 创建/编辑/归档报告 | ❌ | ✅ | ✅ |
| 导出报告（读取型） | ✅ | ✅ | ✅ |
| 创建/更新/关闭分享、查看分享访问日志 | 日志 ✅ / 管理 ❌ | ✅ | ✅ |
| 创建洞察/画像/竞品任务，编辑/删除画像与竞品 | ❌ | ✅ | ✅ |
| 自定义数据上传 | ❌ | ✅ | ✅ |
| 手动触发项目采集 | ❌ | ✅ | ✅ |
| 团队信息/品牌设置、邀请/撤销/成员角色/移除 | ❌ | ❌ | ✅ |
| 切换团队、退出团队 | ✅（非 owner） | ✅（非 owner） | ✅（非 owner） |

- `owner_user_id` 对应成员始终为 admin，不可降级、不可移除、不可退出（`8012` / `8005`）。
- 非 owner 的 admin 不能修改或移除其他 admin，只有 owner 可以；admin 可以管理 editor/viewer。
- 全局管理员（`marketai.admin.emails`）与团队 admin 是两套概念：全局管理员不自动成为团队 admin，数据源管理、LLM 等全局能力保持现状。

### 接口列表（13 个）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v2/teams` | 登录用户 | 我的 active 团队列表（含 `role`、`active` 标记）；无团队时兜底创建默认团队 |
| POST | `/api/v2/teams` | 登录用户 | 创建团队；创建者成为 owner/admin，并设为激活团队 |
| GET | `/api/v2/teams/{id}` | 团队成员 | 团队详情 + 成员列表（active/invited） |
| PUT | `/api/v2/teams/{id}` | admin | 更新名称/描述/plan/brandConfig（字段可空，null 不修改） |
| POST | `/api/v2/teams/{id}/switch` | 团队成员 | 切换激活团队（写 Redis `active_team:{userId}`） |
| PUT | `/api/v2/teams/{id}/members/{userId}/role` | admin | 修改成员角色 `{role}` |
| DELETE | `/api/v2/teams/{id}/members/{userId}` | admin | 移除成员（置 `removed`，保留审计） |
| POST | `/api/v2/teams/{id}/leave` | 团队成员（非 owner） | 退出团队 |
| POST | `/api/v2/teams/{id}/invitations` | admin | 批量邀请 1–20 个邮箱 `{emails:[], role}` |
| GET | `/api/v2/teams/{id}/invitations` | admin | 邀请列表 |
| DELETE | `/api/v2/teams/{id}/invitations/{invitationId}` | admin | 撤销 pending 邀请 |
| GET | `/api/v2/invitations/{token}` | **公开** | 邀请预览；返回团队名、角色、脱敏邮箱、状态、过期时间 |
| POST | `/api/v2/invitations/accept` | 登录用户 | `{token}`；登录邮箱必须与邀请邮箱一致，成功后激活团队 |

### 请求 / 响应示例

创建团队：

```http
POST /api/v2/teams
Content-Type: application/json

{ "name": "增长团队", "description": "市场与增长", "brandConfig": { "primaryColor": "#4F46E5" } }
```

批量邀请（每个邮箱独立处理，单条失败不影响其他邮箱）：

```http
POST /api/v2/teams/12/invitations
{ "emails": ["alice@example.com", "bob@example.com"], "role": "editor" }
```

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "email": "alice@example.com",
      "success": true,
      "invitationId": 31,
      "inviteUrl": "http://localhost:5173/invitation/accept?token=...",
      "errorCode": null,
      "errorMessage": null
    },
    {
      "email": "bob@example.com",
      "success": false,
      "invitationId": null,
      "inviteUrl": null,
      "errorCode": 8011,
      "errorMessage": "该用户已是团队成员"
    }
  ]
}
```

邀请预览（无需登录，不返回原始邮箱与 token）：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "teamName": "增长团队",
    "role": "editor",
    "emailMasked": "a***@example.com",
    "status": "pending",
    "expiresAt": "2026-12-11T10:00:00"
  }
}
```

接受邀请：`POST /api/v2/invitations/accept {"token":"..."}`，成功返回**接受者视角**的 `TeamVO`（`active=true`），并设置激活团队。邀请 token 不存在 `8006`、过期 `8007`、邮箱不匹配 `8008`、已接受/撤销 `8009`。

团队响应 VO：

- `TeamVO`：`id/name/description/ownerUserId/plan/brandConfig/role/memberCount/active/createdAt/updatedAt`。
- `TeamDetailVO`：`TeamVO + members`。
- `TeamMemberVO`：`userId/nickname/email/avatarUrl/role/status/joinedAt/invitedAt`。
- `InvitationVO`：`id/email/role/status/expiresAt/inviteUrl/createdAt`。
- `InviteResultVO`：`email/success/invitationId/inviteUrl/errorCode/errorMessage`。
- `InvitationPreviewVO`：`teamName/role/emailMasked/status/expiresAt`。

### 团队错误码 (8xxx)

| 码 | 名称 | 消息 |
|---|---|---|
| 8001 | `TEAM_NOT_FOUND` | 团队不存在 |
| 8002 | `TEAM_FORBIDDEN` | 无权访问该团队 |
| 8003 | `TEAM_MEMBER_NOT_FOUND` | 团队成员不存在 |
| 8004 | `TEAM_ROLE_FORBIDDEN` | 当前团队角色无权执行此操作 |
| 8005 | `TEAM_OWNER_CANNOT_LEAVE` | 团队所有者不能退出团队 |
| 8006 | `INVITATION_NOT_FOUND` | 邀请不存在 |
| 8007 | `INVITATION_EXPIRED` | 邀请已过期 |
| 8008 | `INVITATION_EMAIL_MISMATCH` | 邀请邮箱与当前账号不一致 |
| 8009 | `INVITATION_ALREADY_USED` | 邀请已被使用或撤销 |
| 8010 | `TEAM_REQUIRED` | 请先选择或创建团队 |
| 8011 | `TEAM_MEMBER_EXISTS` | 该用户已是团队成员 |
| 8012 | `TEAM_OWNER_IMMUTABLE` | 团队所有者不可被修改或移除 |
| 8013 | `TEAM_SELF_REMOVE` | 请使用退出团队接口 |

### 数据源与全局能力的团队边界

数据源配置是全局/用户级能力，不是团队资源，但触达项目的动作必须跟随团队：

| 接口 | 团队上下文 |
|---|---|
| `/api/v2/datasources`、`/my`、`/{code}/config`、`/{code}/test`、`/{code}/enable`、`/stats` | 不要求团队；保持全局/用户级逻辑 |
| `/api/v2/datasources/custom/parse`、`/upload` | 要求团队上下文；项目必须属于当前团队，角色 editor/admin |
| `/api/v2/datasources/{code}/sync?projectId=` | 带 `projectId` 时 `requireProject(EDITOR)`；不带时仅全局管理员 |
| `/api/v2/datasources/sync-logs` | 无 `projectId` 不要求团队；带 `projectId` 时按当前团队校验 viewer |
| `/api/v1/datasource/collect/{projectId}` | `requireProject(EDITOR)`，禁止触发其他团队采集 |
| `/api/v1/datasource/status` | 全局健康检查，跳过团队过滤 |
| `/api/v1/llm/**` | 全局管理员，保持现状 |

- 采集使用**项目所属团队的 owner**（`teams.owner_user_id`）的数据源配置，而不是项目创建者；创建者被移出团队后采集仍继续。
- 项目级同步进度 WebSocket 推送给项目所属团队的 active 成员；源级聚合事件仍广播给已认证连接。
- 自定义上传向导只加载当前团队的非归档项目；上传时后端仍按团队 + editor 校验。

## 团队看板 (`/api/v2/board`、`/api/v2/activities`) — 2026-12-05

基础路径 `/api/v2/board` 与 `/api/v2/activities`，全部返回 `Result<T>`，成功 `code=0`。**业务错误统一返回 HTTP 200 + 非 0 `code`（8xxx），只有 Spring Security 未认证/无权限才走真实 401/403。** 任务、项目必须属于当前团队；查看类接口最低 viewer，写操作最低 editor。

### 接口列表（8 个）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v2/board/tasks?projectId={id}` | viewer | 返回 `{todo:[], in_progress:[], review:[], done:[]}`，按 `position,id` 升序 |
| POST | `/api/v2/board/tasks` | editor | 创建任务；`status/category/priority` 缺省回退 `todo/research/normal` |
| PUT | `/api/v2/board/tasks/{id}` | editor | 全量更新；可空字段传 `null` 即清空 |
| PUT | `/api/v2/board/tasks/{id}/move` | editor | 移动/排序；校验 `oldStatus/oldPosition`，必要时重排目标列 |
| DELETE | `/api/v2/board/tasks/{id}` | editor | 硬删除任务与评论，子任务仅解绑父任务 |
| POST | `/api/v2/board/tasks/{id}/comments` | editor | 创建评论，解析 `@昵称`，作者不通知自己 |
| GET | `/api/v2/board/tasks/{id}/comments` | viewer | 按 `created_at ASC` 返回评论与提及用户 |
| GET | `/api/v2/activities` | viewer | 团队活动流，`beforeId` 游标分页，可按 `entityType/entityId` 过滤 |

### 查询看板任务

```http
GET /api/v2/board/tasks?projectId=12
X-Team-Id: 3
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "todo": [
      {
        "id": 101,
        "projectId": 12,
        "parentTaskId": null,
        "title": "梳理竞品定价策略",
        "description": "<p>对比三家竞品的定价</p>",
        "status": "todo",
        "category": "competitor",
        "priority": "high",
        "assignee": { "id": 7, "nickname": "小明", "avatarUrl": null },
        "createdBy": { "id": 3, "nickname": "小红", "avatarUrl": null },
        "dueDate": "2026-12-10",
        "position": 1000,
        "aiAssisted": false,
        "relatedReportId": null,
        "relatedPersonaId": null,
        "relatedCompetitorId": 5,
        "completedAt": null,
        "createdAt": "2026-12-05T10:00:00",
        "updatedAt": "2026-12-05T10:00:00",
        "commentCount": 2,
        "subtaskCount": 0
      }
    ],
    "in_progress": [],
    "review": [],
    "done": []
  }
}
```

### 创建任务

```http
POST /api/v2/board/tasks
{ "projectId": 12, "title": "梳理竞品定价策略", "category": "competitor", "priority": "high", "assigneeId": 7, "dueDate": "2026-12-10" }
```

```json
{ "code": 0, "message": "success", "data": { "id": 101, "projectId": 12, "title": "梳理竞品定价策略", "status": "todo", "category": "competitor", "priority": "high", "position": 1000, "commentCount": 0, "subtaskCount": 0 } }
```

`projectId/title` 必填，`title` ≤ 200 字符；`assigneeId` 必须是团队 active 成员；`parentTaskId` 必须同项目且父任务自身不能有父任务。

### 更新任务

全量提交可编辑字段；`title/status/category/priority/aiAssisted` 必填，其余可空字段传 `null` 清空。状态变化时服务端维护 `completed_at` 并写活动。

```http
PUT /api/v2/board/tasks/101
{ "title": "梳理竞品定价策略", "description": "<p>更新后的描述</p>", "status": "in_progress", "category": "competitor", "priority": "high", "assigneeId": 7, "dueDate": "2026-12-12", "aiAssisted": false, "parentTaskId": null, "relatedReportId": null, "relatedPersonaId": null, "relatedCompetitorId": 5 }
```

```json
{ "code": 0, "message": "success", "data": { "id": 101, "status": "in_progress", "position": 1000, "completedAt": null } }
```

### 移动 / 排序任务

`newPosition` 是目标列内 0 基索引；`oldStatus/oldPosition` 是任务当前持久化值，用于乐观锁。成功返回 `{ task, rebalanced }`；`rebalanced=true` 表示目标列 position 已按 1000 步长重排，前端应静默重拉。

```http
PUT /api/v2/board/tasks/101/move
{ "newStatus": "done", "newPosition": 0, "oldStatus": "in_progress", "oldPosition": 1000 }
```

```json
{ "code": 0, "message": "success", "data": { "task": { "id": 101, "status": "done", "position": 1000, "completedAt": "2026-12-05T11:30:00" }, "rebalanced": false } }
```

冲突（数据库当前 `status/position` 与请求旧值不一致）返回 `8015`。

### 删除任务

```http
DELETE /api/v2/board/tasks/101
```

```json
{ "code": 0, "message": "success", "data": null }
```

### 创建评论

`content` 为 Markdown 原文，长度 1–5000；`@昵称` 会被解析为团队成员（昵称或邮箱前缀，忽略非成员并去重），被提及者在线时收到 `mention` WebSocket 消息。

```http
POST /api/v2/board/tasks/101/comments
{ "content": "请 @小明 确认下定价数据 **本周五** 前。" }
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "id": 9001,
    "taskId": 101,
    "author": { "id": 3, "nickname": "小红", "avatarUrl": null },
    "content": "请 @小明 确认下定价数据 **本周五** 前。",
    "mentionedUsers": [{ "id": 7, "nickname": "小明", "avatarUrl": null }],
    "createdAt": "2026-12-05T11:00:00",
    "updatedAt": "2026-12-05T11:00:00"
  }
}
```

### 查询评论

```http
GET /api/v2/board/tasks/101/comments
```

```json
{ "code": 0, "message": "success", "data": [{ "id": 9001, "taskId": 101, "author": { "id": 3, "nickname": "小红", "avatarUrl": null }, "content": "请 @小明 确认下定价数据 **本周五** 前。", "mentionedUsers": [{ "id": 7, "nickname": "小明", "avatarUrl": null }], "createdAt": "2026-12-05T11:00:00", "updatedAt": "2026-12-05T11:00:00" }] }
```

### 查询活动流

`limit` 默认 20、范围 1–100；`beforeId` 传上一页最后一条的 `id`，查询使用 `id < beforeId` 游标。实际 SQL 按 `ORDER BY id DESC` 倒序返回。

```http
GET /api/v2/activities?teamId=3&limit=20&entityType=task&entityId=101
```

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "items": [
      {
        "id": 8801,
        "teamId": 3,
        "actorId": 3,
        "actor": { "id": 3, "nickname": "小红", "avatarUrl": null },
        "actorType": "user",
        "action": "moved",
        "entityType": "task",
        "entityId": 101,
        "metadata": { "title": "梳理竞品定价策略", "oldStatus": "in_progress", "newStatus": "done", "oldIndex": 0, "newIndex": 0 },
        "createdAt": "2026-12-05T11:30:00"
      }
    ],
    "hasMore": false
  }
}
```

### 实时协作 WebSocket

端点 `ws://{host}/ws/board/{projectId}?token=<JWT>`（生产为 `wss`）。握手阶段校验 JWT、项目存在且当前用户是项目所属团队 active 成员；广播前再按团队 active 成员过滤。

普通消息统一为 `{type, actorId, data, activity, timestamp}`，其中 `activity` 是**附带的活动流条目字段**（含解析后的 `metadata`），不是独立消息类型。

| 消息类型 | 说明 |
|---|---|
| `task_created` / `task_updated` / `task_moved` / `task_deleted` | `data` 为任务 VO（删除为 `{taskId}`），附 `activity`；前端按 `actorId === 当前用户` 忽略自己触发的任务事件 |
| `comment_added` | `data` 为评论 VO，用于评论数 +1，附 `activity` |
| `mention` | 独立定向消息 `{type, actorId, data, timestamp}`（无 `activity`），仅发送给被提及用户，`data` 含 `taskId/title`，不落通知表 |

### 看板错误码

| 码 | 名称 | 消息 |
|---|---|---|
| 8014 | `BOARD_TASK_NOT_FOUND` | 看板任务不存在 |
| 8015 | `BOARD_TASK_CONFLICT` | 任务已被其他成员移动，请刷新后重试 |

## 报告内联批注 (`/api/v2/reports/{reportId}/annotations`、`/api/v2/annotations`) — 2026-12-05

报告编辑器内的团队内联批注：选中 block 文本创建批注，在线程中讨论并 @ 提及成员；AI 在讨论达到条件时给出修改建议，可将建议应用到 `rich_text` / `ai_insight` 并生成新版本。全部返回 `Result<T>`，成功 `code=0`；业务失败统一 HTTP 200 + 7xxx/8xxx。

### 接口列表（11 个）

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v2/reports/{reportId}/annotations` | viewer | 一次返回报告全部批注及其评论（按 `created_at,id` 升序） |
| POST | `/api/v2/reports/{reportId}/annotations` | viewer | 创建批注，可选 `initialComment`；创建前前端先保存报告 |
| PUT | `/api/v2/annotations/{id}` | editor | 更新状态，仅允许 `open` / `resolved` |
| POST | `/api/v2/annotations/{id}/resolve` | editor | 标记已解决，幂等；写 `resolvedBy/resolvedAt` |
| DELETE | `/api/v2/annotations/{id}` | editor | 删除批注并级联删除评论 |
| POST | `/api/v2/annotations/{id}/comments` | viewer | 创建 Markdown 评论并解析 `@昵称` |
| PUT | `/api/v2/annotations/{id}/comments/{commentId}` | 作者或 admin | 编辑评论 |
| DELETE | `/api/v2/annotations/{id}/comments/{commentId}` | 作者或 admin | 删除评论 |
| POST | `/api/v2/annotations/{id}/ai-suggest` | editor | 调用 LLM 生成建议，插入 AI 评论并缓存 24 小时 |
| POST | `/api/v2/annotations/{id}/apply-ai-suggestion` | editor | 应用缓存建议、报告 `version+1` 并写版本快照 |
| POST | `/api/v2/annotations/{id}/convert-to-task` | editor | 创建关联报告的看板任务并把批注置为 `converted_to_task` |

创建/查看/评论最低 viewer；解决/重新打开、删除批注、转任务、AI 生成/应用最低 editor；评论编辑/删除由 Service 校验作者或团队 admin。

### 查询批注列表

```http
GET /api/v2/reports/88/annotations
X-Team-Id: 3
```

```json
{
  "code": 0,
  "message": "success",
  "data": [
    {
      "id": 501,
      "reportId": 88,
      "userId": 3,
      "author": { "id": 3, "nickname": "小红", "avatarUrl": null },
      "blockId": "blk_2",
      "selection": {
        "startOffset": 12,
        "endOffset": 20,
        "text": "增量市场",
        "prefix": "当前仍属于",
        "suffix": "，但竞争加剧"
      },
      "highlightType": "discussion",
      "status": "open",
      "resolvedBy": null,
      "resolvedAt": null,
      "createdAt": "2026-12-05T10:00:00",
      "updatedAt": "2026-12-05T10:00:00",
      "comments": [
        {
          "id": 9001,
          "annotationId": 501,
          "author": { "id": 7, "nickname": "小明", "avatarUrl": null },
          "content": "同意，建议补充 **付费意愿** 数据。",
          "mentionedUsers": [{ "id": 3, "nickname": "小红", "avatarUrl": null }],
          "aiGenerated": false,
          "createdAt": "2026-12-05T10:05:00",
          "updatedAt": "2026-12-05T10:05:00"
        }
      ]
    }
  ]
}
```

### 创建批注

`blockId` 必须是报告 `blocks` 中存在的块，`page_break` 不允许批注；`selection.text` 非空且 ≤2000 字符，`startOffset >= 0`、`endOffset > startOffset`，`prefix/suffix` ≤32；`highlightType` 缺省 `discussion`，仅允许 `discussion/info`；`initialComment` ≤5000 字符。

```http
POST /api/v2/reports/88/annotations
{
  "blockId": "blk_2",
  "selection": { "startOffset": 12, "endOffset": 20, "text": "增量市场", "prefix": "当前仍属于", "suffix": "，但竞争加剧" },
  "highlightType": "discussion",
  "initialComment": "这里的判断依据是什么？"
}
```

```json
{ "code": 0, "message": "success", "data": { "id": 501, "reportId": 88, "blockId": "blk_2", "highlightType": "discussion", "status": "open", "selection": { "startOffset": 12, "endOffset": 20, "text": "增量市场", "prefix": "当前仍属于", "suffix": "，但竞争加剧" }, "comments": [{ "id": 9000, "content": "这里的判断依据是什么？", "aiGenerated": false }] } }
```

### 更新状态 / 标记已解决

```http
PUT /api/v2/annotations/501
{ "status": "resolved" }

POST /api/v2/annotations/501/resolve
```

```json
{ "code": 0, "message": "success", "data": { "id": 501, "status": "resolved", "resolvedBy": { "id": 3, "nickname": "小红", "avatarUrl": null }, "resolvedAt": "2026-12-05T10:30:00" } }
```

`PUT` 仅允许 `open/resolved`；`converted_to_task` 只能由转任务接口设置。状态未变化时幂等返回，不重复广播。重新打开使用 `PUT { "status": "open" }`，同时清空 `resolvedBy/resolvedAt`。

### 删除批注

```http
DELETE /api/v2/annotations/501
```

```json
{ "code": 0, "message": "success", "data": null }
```

### 评论

`content` 为 Markdown 原文，trim 后 1–5000 字符；`@昵称` 只解析报告所属团队的 active 成员（昵称或邮箱前缀，去重）。`mentionedUsers` 返回全部解析结果（含作者），`mention` WebSocket 通知排除作者。

```http
POST /api/v2/annotations/501/comments
{ "content": "请 @小明 补充一下 **付费意愿** 的数据。" }
```

```json
{ "code": 0, "message": "success", "data": { "id": 9002, "annotationId": 501, "author": { "id": 3, "nickname": "小红", "avatarUrl": null }, "content": "请 @小明 补充一下 **付费意愿** 的数据。", "mentionedUsers": [{ "id": 7, "nickname": "小明", "avatarUrl": null }], "aiGenerated": false, "createdAt": "2026-12-05T10:10:00", "updatedAt": "2026-12-05T10:10:00" } }
```

```http
PUT /api/v2/annotations/501/comments/9002
{ "content": "已更新：请 @小明 明早前补充数据。" }

DELETE /api/v2/annotations/501/comments/9002
```

编辑返回更新后的评论 VO；删除返回 `data: null`。非作者操作需要团队 admin（8004）。

### 生成 / 应用 AI 建议

手动生成忽略共识判断，始终返回 `suggestion` 与 `modifiedBlockContent`；同时插入一条 `aiGenerated=true` 的评论并缓存建议（Redis TTL 24 小时）。缓存缺失、过期或与批注 block 不一致时应用返回 7017。

```http
POST /api/v2/annotations/501/ai-suggest
```

```json
{ "code": 0, "message": "success", "data": { "suggestion": "建议补充付费意愿区间。", "modifiedBlockContent": "<p>当前仍属于增量市场，但竞争加剧，建议补充付费意愿区间。</p>", "comment": { "id": 9003, "content": "建议补充付费意愿区间。", "aiGenerated": true } } }
```

```http
POST /api/v2/annotations/501/apply-ai-suggestion
```

```json
{ "code": 0, "message": "success", "data": { "blockId": "blk_2", "version": 6, "annotation": { "id": 501, "status": "resolved", "resolvedAt": "2026-12-05T10:40:00" } } }
```

仅 `rich_text`（写 `config.html`，AI 输出经 Jsoup `Safelist.relaxed()` 净化）与 `ai_insight`（写 `config.content`）可应用；其他类型返回 7019。应用成功后报告版本 +1 并写入 `report_versions` 快照（`changedBy=ai`），批注置 `resolved`。

### 转看板任务

报告必须关联项目；服务端用选中文本摘要（≤80 字，空则“批注跟进”）作为标题，附带报告链接与最近讨论摘要作为描述，创建 `category=report`、`status=todo` 的任务并关联 `relatedReportId`；批注置 `converted_to_task`，同一事务回滚。

```http
POST /api/v2/annotations/501/convert-to-task
```

```json
{ "code": 0, "message": "success", "data": { "taskId": 101, "annotation": { "id": 501, "status": "converted_to_task", "resolvedAt": "2026-12-05T10:45:00" } } }
```

已转任务的批注再次转换返回 `400`；报告缺少项目同样返回 `400`。

### 实时协作 WebSocket

端点 `ws://{host}/ws/report-annotations/{reportId}?token=<JWT>`（生产为 `wss`）。握手阶段校验 JWT、报告存在且当前用户是报告所属团队 active 成员；广播前重新查询团队 active 成员，查询失败 fail closed。

消息统一为 `{type, actorId, reportId, annotationId, data, timestamp}`，共 8 种类型：

| 消息类型 | 说明 |
|---|---|
| `annotation_created` / `annotation_updated` | `data` 为批注 VO（含评论）；`annotation_updated` 也用于解决/重开/转任务/应用 AI 后 |
| `annotation_deleted` | `data` 为 `{id, reportId}` |
| `comment_added` / `comment_updated` / `comment_deleted` | `data` 为评论 VO（删除为 `{id, annotationId}`） |
| `ai_comment_added` | `data` 为 AI 评论 VO |
| `mention` | 独立定向消息，仅发送给被提及用户（排除作者），不落通知表 |

### 批注错误码

| 码 | 名称 | 消息 |
|---|---|---|
| 7015 | `ANNOTATION_NOT_FOUND` | 批注不存在 |
| 7016 | `ANNOTATION_COMMENT_NOT_FOUND` | 批注评论不存在 |
| 7017 | `ANNOTATION_AI_SUGGESTION_NOT_FOUND` | AI 建议不存在或已过期 |
| 7018 | `ANNOTATION_AI_SUGGESTION_FAILED` | AI 建议生成失败 |
| 7019 | `ANNOTATION_BLOCK_NOT_SUPPORTED` | 该内容块不支持自动应用修改 |

## 分页规范

```json
// 请求参数
{ "page": 1, "size": 12 }

// 响应格式
{
  "code": 0,
  "data": {
    "records": [...],
    "total": 100,
    "page": 1,
    "size": 12,
    "pages": 9
  }
}
```

## 认证流程

```
1. POST /api/v1/auth/register  →  返回 { token, user }
2. POST /api/v1/auth/login     →  返回 { token, user }
3. 后续请求携带 Authorization: Bearer <token>
4. JwtAuthenticationFilter 解析 token → 注入 User 到 SecurityContext
5. Controller 通过 @AuthenticationPrincipal User user 获取当前用户
```
