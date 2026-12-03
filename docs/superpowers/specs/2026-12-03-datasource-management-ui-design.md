# 数据源管理前端与实时日志设计（Phase 2.2）

- 日期：2026-12-03
- 状态：待审批
- 范围：`/settings/datasources` 数据源管理页、四个数据源 UI 组件、`useDataSources` composable、`/ws/sync-logs` 实时日志后端、管理员权限与路由、Vite/Nginx WebSocket 代理
- 不在范围：普通用户级数据源配置页、真实数据源采集逻辑修改、数据源配置 schema 的后端动态下发、前端自动化测试框架

---

## 1. 背景与目标

Phase 2.1 已完成真实数据源、数据库配置、采集调度、同步日志和 v2 API，但没有管理界面。本任务补一个**管理员**使用的数据源管理页：

1. 顶部统计：已接入数据源、今日同步条数、数据质量、异常数。
2. 已连接数据源按 category 分组展示，含状态点、同步频率、今日数据量、配置/启停/同步操作。
3. 未启用数据源以卡片网格展示，点击配置。
4. 配置弹窗按数据源 schema 动态渲染，支持 API Key 显示/隐藏、测试连接、保存。
5. 底部实时同步日志：初始分页 + `/ws/sync-logs` 推送，保留最近 50 条。
6. 自定义 CSV/Excel/JSON 上传三步向导：项目选择 + 拖拽文件、列映射、预览/导入。
7. 移动端列表改为单列卡片。

---

## 2. 非目标

- 不做普通用户 `/my` 配置页；本页只对管理员开放。
- 不把 `configSchema` 放进后端 VO；schema 是 UI 关注点，前端静态定义。
- 不实现新的数据源连接器或修改采集算法。
- 不做前端单元测试（项目当前没有测试框架）；用 `vue-tsc` 构建 + ESLint 验证。
- 不做 WebSocket 日志的持久化/回放；初始日志仍走 `GET /sync-logs`。
- 不做多实例 WebSocket 广播（单实例假设，沿用现有架构）。

---

## 3. 现状与约束

| 项 | 现状 | 本设计如何处理 |
|---|---|---|
| 页面/路由 | 没有 `/settings/datasources` | 新增路由与侧边栏入口，仅管理员可见 |
| 管理员标识 | `UserInfo` 无 `isAdmin`，后端各 Controller 自己解析 | 新增共享 `AdminChecker`，给 `UserInfo`/`LoginResponse` 加 `isAdmin` |
| v2 API 调用 | `request.ts` baseURL 固定 `/api/v1` | 抽出 `createClient(baseURL)`，导出 v2 方法，复用同一拦截器 |
| 实时日志 | 只有 `/ws/datasource-sync` 进度，`SyncLogger` 只落库 | 新增 `/ws/sync-logs`，`SyncLogger` 发布事件，管理员连接接收 |
| 前端依赖 | 已有 headlessui、heroicons；没有 `@vueuse/core` | 新增 `@vueuse/core`；npm 不可达时用本地同名 composable 兜底 |
| WebSocket 代理 | Vite/Nginx 只代理 `/api` | Vite `/ws` + Nginx `/ws/` Upgrade |
| 今日数据量 | `stats` 只有 `today.syncs` 和逐源 `todaySyncs` | 增加 `today.records` / `SourceItem.todayRecords` |
| 手动频率 | 后端 `syncIntervalHours` 只允许 1–168 | 0 表示仅手动，调度器跳过 0；手动同步仍可用 |
| 自定义上传 | 后端要求 `projectId` | 向导增加项目选择器 |
| 配置 schema | 后端 `DataSourceVO` 没有 | 前端 `SOURCE_META` 静态定义 |
| 数据源描述/图标 | 后端没有 | 前端静态元数据/品牌色/徽章 |

---

## 4. 关键决策

### 4.1 管理员全局管理（用户已确认）

- 页面、路由、侧边栏入口只对 `isAdmin=true` 的用户开放。
- 使用全局接口：`GET /datasources`、`PUT /{code}/config`、`POST /{code}/test`、`POST /{code}/enable`、`POST /{code}/sync`、`GET /sync-logs`、`GET /stats`。
- `GET /datasources` 与 `GET /stats` 增加管理员校验；`GET /my` 保持登录用户可用；`GET /sync-logs` 保持管理员全部/普通用户自己项目的过滤。
- WebSocket 日志只推送给管理员连接。

### 4.2 管理员标识由后端下发

- 新增 `common/AdminChecker`，统一解析 `marketai.admin.emails`。
- `UserInfo` / `LoginResponse` 增加 `Boolean isAdmin`；`AuthServiceImpl` 在登录、`/me`、更新资料时填充。
- `DataSourceV2Controller` 改用 `AdminChecker`（删除私有 admin 解析），保持行为一致。
- `GET /datasources` 与 `GET /stats` 增加 `checkAdmin`；`GET /my` 保持登录用户；`GET /sync-logs` 保持现有过滤。
- `WebSocketAuthInterceptor` 使用 `AdminChecker` 把 `isAdmin` 写入会话属性。

### 4.3 实时日志用 Spring 事件解耦

- `SyncLogger.finish` 写库成功后发布 `SyncLogCreatedEvent(DataSyncLog)`。
- `SyncLogWebSocketHandler` 监听事件，用 `DataSourceMapper` 补 `sourceCode/sourceName`，组装 `SyncLogMessage`，只广播给 `isAdmin=true` 的会话。
- 这样 `SyncLogger` 不依赖 WebSocket 处理器；采集逻辑与推送解耦。

### 4.4 `configSchema` 由前端静态定义

每个 source code 对应一份 `ConfigField[]`，字段类型：

- `text`：base_url、user_agent、health_app_id
- `password`：api_key（带显示/隐藏）
- `number`：rate_limit_per_minute、page_limit
- `switch`：respect_robots_txt
- `select`：同步频率（单独字段，不属于 config）

`custom_upload` 不展示配置表单，卡片操作是“上传数据”。

### 4.5 “手动”同步 = `syncIntervalHours=0`

- 后端允许 0；`CollectorScheduler.isDue` 对 `<=0` 返回 false，定时调度跳过。
- `enabled` 仍为 true，所以 `POST /{code}/sync` 可用。
- UI 频率下拉：1h / 4h / 6h / 12h / 24h / 手动(0)。

### 4.6 今日数据量

- `DataSourceStatsVO.Today` 增加 `records`（今日日志 `recordsCount` 之和）。
- `SourceItem` 增加 `todayRecords`（该源今日 `recordsCount` 之和）。
- 前端“今日同步条数”用 `today.records`；逐源“今日数据量”用 `todayRecords`。

### 4.7 WebSocket 依赖与代理

- `@vueuse/core` 加入 dependencies；`useWebSocket` 支持自动重连。
- Vite：`/ws` → `http://localhost:8080`，`ws: true`。
- Nginx：`location /ws/`，`proxy_http_version 1.1`，`Upgrade`/`Connection` headers，`proxy_read_timeout 3600s`。
- 前端 URL 由 `location` 推导：开发走 Vite 代理，生产走同源 Nginx；token 放在查询串。

### 4.8 Builder-check 决议

1. **重新启用入口**：可用卡片同时提供“配置”和“启用”；配置弹窗提供“保存”与“保存并启用”（仅 `connectorAvailable=true` 时显示后者）。
2. **管理员上传范围**：向导只加载当前管理员的非归档项目（草稿 `status=0` + 活跃 `status=1`，排除归档 `status=2`）；不新增“全量项目”接口，不放开 upload 归属校验。管理员没有非归档项目时向导禁用并提示先创建项目。
3. **全局读接口**：`GET /api/v2/datasources` 与 `GET /api/v2/datasources/stats` 增加管理员校验；`GET /my` 保持登录用户可用；`GET /sync-logs` 保持“管理员看全部、普通用户看自己项目”。
4. **未实现连接器**：可用网格保留并显示“待接入”徽章；允许保存配置，但禁用“启用”与“测试连接”。
5. **自定义上传写入同步日志**：上传完成后通过 `SyncLogger` 写一条 `sync_type=manual`、`source=custom_upload`、`recordsCount=importedRows` 的日志，状态 success/partial/failed；因此会进入今日数据量、统计与 WS 实时日志。
6. **管理员信息加载**：路由守卫在 token 存在但 `userInfo` 缺失/无 `isAdmin` 时先 `await userStore.ensureUserInfo()`，再判断权限，避免刷新页面后管理员被误重定向。

---

## 5. 后端设计

### 5.1 `AdminChecker`

```java
@Component
public class AdminChecker {
    @Value("${marketai.admin.emails:demo@marketai.com}")
    private String adminEmails;

    public boolean isAdmin(String email);
    public boolean isAdmin(User user);
}
```

- 逗号分隔、trim、大小写敏感，与现有 Controller 语义一致。
- `AuthServiceImpl` 注入并填充 `isAdmin`。
- `DataSourceV2Controller` 改用该组件（删除 `adminEmails` 字段和私有 `isAdmin`）。
- `WebSocketAuthInterceptor` 注入并设置 `ATTR_IS_ADMIN`。

### 5.2 用户信息

- `UserInfo` 增加 `private Boolean isAdmin;`
- `LoginResponse` 增加 `private Boolean isAdmin;`
- `AuthServiceImpl.login` 与 `toUserInfo` 填充 `adminChecker.isAdmin(user.getEmail())`。
- 前端 `types/auth.ts` 的 `UserInfo`/`LoginResponse` 增加 `isAdmin: boolean`；`stores/user.ts` 的 `login` 写入；增加 `isAdmin` computed。
- `stores/user.ts` 增加 `ensureUserInfo()`：token 存在但 `userInfo` 为空或 `isAdmin` 未定义时调用 `/auth/me`；路由守卫在权限判断前调用。

### 5.3 同步日志 WebSocket

新增：

- `ai/datasource/dto/SyncLogMessage.java`
  ```java
  Long id; Long sourceId; String sourceCode; String sourceName;
  Long projectId; String syncType; String status;
  Integer recordsCount; String errorMessage; Integer durationMs;
  LocalDateTime startedAt; LocalDateTime completedAt;
  ```
- `ai/datasource/event/SyncLogCreatedEvent.java`（携带 `DataSyncLog`）
- `ai/datasource/ws/SyncLogWebSocketHandler.java`
  - `TextWebSocketHandler`，维护 `Set<WebSocketSession>`。
  - `@EventListener onSyncLogCreated(SyncLogCreatedEvent)`：查询 `DataSourceMapper.selectById(sourceId)` 补 code/name；构建 `SyncLogMessage`；只向 `ATTR_IS_ADMIN=true` 的会话发送。
  - 序列化失败/发送失败只记日志并移除会话，不影响采集。
- `SyncLogger`：
  - 注入 `ApplicationEventPublisher`。
  - `logMapper.insert(log)` 后 `publisher.publishEvent(new SyncLogCreatedEvent(log))`。
  - 现有 `start/finish/getRecentLogs/getSourceStats` 行为不变。
- `WebSocketConfig` 注册第二个端点：
  ```java
  registry.addHandler(syncLogWebSocketHandler, "/ws/sync-logs")
          .addInterceptors(webSocketAuthInterceptor)
          .setAllowedOriginPatterns("*");
  ```
- `WebSocketAuthInterceptor` 增加 `ATTR_IS_ADMIN` 属性；认证通过后写入。
- `SecurityConfig` 已有 `/ws/**` permitAll，无需改。

### 5.4 今日数据量

`DataSourceManagementService.stats`：

- `Map<Long, Long> todayRecordsBySource = todayLogs.stream()
    .filter(log -> log.getSourceId() != null)
    .collect(groupingBy(sourceId, summingLong(recordsCount)))`
- `Today.records = todayLogs.stream().mapToLong(recordsCount).sum()`
- `SourceItem.todayRecords = todayRecordsBySource.getOrDefault(id, 0L)`
- `DataSourceStatsVO.Today` 增加 `long records`；`SourceItem` 增加 `long todayRecords`。

### 5.5 手动频率

- `DataSourceManagementService` 的 `MIN_SYNC_INTERVAL_HOURS` 改为 0；校验 0–168。
- `CollectorScheduler.isDue`：`syncIntervalHours == null || syncIntervalHours <= 0` → false。
- `CollectorSchedulerTest` 增加“0 表示仅手动，不到期”用例。
- `DataSourceManagementServiceTest` 更新 0 合法、-1/169 非法。
- `docs/03-api-design.md` 的同步间隔说明改为 0–168，0=手动。

### 5.6 自定义上传写同步日志

- `CustomDataSourceServiceImpl.upload` 在批量写入后调用 `SyncLogger.start(sourceId, projectId, "manual")` 与 `finish(ctx, importedRows, status, errorMessage)`。
- 状态：`importedRows == totalRows` → `success`；`importedRows > 0` 且有非法/重复行 → `partial`；`importedRows == 0 && totalRows > 0` → `failed`。
- `errorMessage`：首条错误或“N 行非法”的摘要；成功时为 null。
- `sourceId` 为 `custom_upload` 数据源 id；该日志会触发 `SyncLogCreatedEvent`，进入 `/ws/sync-logs` 与今日统计。
- 解析/列映射阶段失败（尚未进入行循环）不写同步日志，直接返回 6003。

---

## 6. API 与消息契约

### 6.1 现有接口

- `GET /api/v2/datasources` → `DataSourceVO[]`
- `PUT /api/v2/datasources/{code}/config` → `DataSourceVO`
- `POST /api/v2/datasources/{code}/test` → `{healthy, latencyMs, message}`
- `POST /api/v2/datasources/{code}/enable` → `DataSourceVO`
- `POST /api/v2/datasources/{code}/sync` → string
- `GET /api/v2/datasources/sync-logs?page&size&sourceId&projectId&status` → `PageResult<SyncLogVO>`
- `GET /api/v2/datasources/stats?days=7` → `DataSourceStatsVO`
- `POST /api/v2/datasources/custom/parse` (multipart file) → `CustomParseResultVO`
- `POST /api/v2/datasources/custom/upload` (file, projectId, columnMapping) → `CustomUploadResultVO`

### 6.2 WebSocket

- URL：`ws(s)://<host>/ws/sync-logs?token=<JWT>`
- 仅管理员连接会收到消息。
- 消息：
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
    "startedAt": "2026-12-03 10:00:00",
    "completedAt": "2026-12-03 10:00:01"
  }
  ```

---

## 7. 前端设计

### 7.1 依赖与基础设施

- `package.json` 增加 `"@vueuse/core": "^13.x"`（按安装时最新稳定版；若 npm 不可达，用本地 `useWebSocket` 兼容实现并记录）。
- `vite.config.ts` 增加：
  ```ts
  '/ws': { target: 'http://localhost:8080', changeOrigin: true, ws: true }
  ```
- `frontend/nginx.conf` 增加 `/ws/` WebSocket location。
- `request.ts` 重构为 `createClient(baseURL)`：
  - 保留现有 `get/post/put/del`（v1）导出。
  - 新增 `v2get/v2post/v2put`，baseURL `/api/v2`，复用同一请求/响应拦截器。
  - 新增 `v2upload(url, formData, onProgress)`，用 `onUploadProgress` 返回进度；不要手动设置 `Content-Type`，让浏览器带 boundary。

### 7.2 类型与静态元数据

`types/datasource.ts`：

```ts
export type DataSourceCategory = 'search' | 'social' | 'review' | 'custom'
export type DataSourceStatus = 'healthy' | 'warning' | 'error' | 'disabled'

export interface ConfigField {
  key: string
  label: string
  type: 'text' | 'password' | 'number' | 'switch'
  placeholder?: string
  min?: number
  max?: number
  sensitive?: boolean
  description?: string
}

export interface DataSource {
  id: number
  code: string
  name: string
  category: DataSourceCategory
  enabled: boolean
  syncIntervalHours: number
  status: DataSourceStatus
  lastHealthCheckAt: string | null
  lastSyncAt: string | null
  config: Record<string, unknown>
  connectorAvailable: boolean
  configSchema: ConfigField[]
}

export interface SourceStatsItem {
  code: string
  status: DataSourceStatus
  lastSyncAt: string | null
  todaySyncs: number
  todayRecords: number
  avgConfidence: number | string
}

export interface DataSourceStats {
  enabledSourceCount: number
  errorSourceCount: number
  today: { syncs: number; success: number; failed: number; records: number }
  last7Days: { successRate: number; records: number; avgConfidence: number | string }
  sources: SourceStatsItem[]
}

export interface SyncLog {
  id: number
  sourceId: number
  sourceCode?: string | null
  projectId: number | null
  syncType: string
  status: 'success' | 'failed' | 'partial'
  recordsCount: number
  errorMessage: string | null
  durationMs: number
  startedAt: string
  completedAt: string
}

export interface TestResult { healthy: boolean; latencyMs: number; message: string }
export interface CustomParseResult {
  fileType: string; columns: string[]; preview: Record<string, string>[]; totalRows: number
}
export interface CustomUploadResult {
  totalRows: number; importedRows: number; skippedRows: number;
  invalidRows: number; errors: { row: number; message: string }[]
}
```

`utils/datasourceMeta.ts`：

- `CATEGORY_META`：search/social/review/custom → 中文名、顺序、图标、色调。
- `SOURCE_META`：code → `{ description, icon, brandColor, badge?: '推荐' | 'Pro', configSchema }`。
- 覆盖 9 个 source：google_trends、baidu_index、weibo、twitter、reddit、zhihu、g2、app_store、custom_upload。
- 图标优先用 `@heroicons/vue` 的通用图标（如 GlobeAltIcon、MagnifyingGlassIcon、ChatBubbleLeftRightIcon、AtSymbolIcon、DocumentTextIcon、CloudArrowUpIcon）；品牌色用 Tailwind class。

### 7.3 `useDataSources`

```ts
export function useDataSources() {
  const sources = ref<DataSource[]>([])
  const stats = ref<DataSourceStats | null>(null)
  const logs = ref<SyncLog[]>([])
  const loading = ref(false)

  async function loadAll(): Promise<void>
  async function updateConfig(code: string, config: Record<string, unknown>,
                              syncIntervalHours: number): Promise<DataSource>
  async function testConnection(code: string): Promise<TestResult>
  async function toggleSource(code: string, enabled: boolean): Promise<DataSource>
  async function triggerSync(code: string): Promise<string>
  async function fetchLogs(size = 50): Promise<SyncLog[]>
  async function parseUpload(file: File): Promise<CustomParseResult>
  async function uploadCustom(projectId: number, file: File,
                              mapping: Record<string, string>,
                              onProgress?: (percent: number) => void): Promise<CustomUploadResult>
  return { sources, stats, logs, loading, loadAll, updateConfig, testConnection,
           toggleSource, triggerSync, fetchLogs, parseUpload, uploadCustom }
}
```

- `loadAll` 并行请求 `/datasources` 与 `/stats`、初始 `/sync-logs`。
- `sources` 合并 `SOURCE_META[code].configSchema` 和描述/图标元数据。
- 成功后刷新 `sources`/`stats`；错误由调用方 toast。
- `triggerSync` 不带 projectId（管理员全量同步）。

### 7.4 页面 `views/datasources/DataSourceView.vue`

结构：

```text
PageHeader("数据源管理", "管理搜索、社交、评测与自定义数据源")
├─ 统计卡片 grid-cols-1 sm:grid-cols-2 xl:grid-cols-4
│  已接入数据源 / 今日同步条数 / 数据质量 / 异常数
├─ 已连接数据源（按 category 分组）
│  分组标题 + 数量
│  桌面表格行 / 移动端单列卡片
│  每行：图标 + 名称/描述 + 状态点 + 频率 + 今日数据量 + 操作
├─ 可用数据源 grid-cols-1 sm:grid-cols-2 xl:grid-cols-3
│  DataSourceCard mode="available"
├─ 实时同步日志
│  SyncLogStream
├─ DataSourceConfigModal
└─ CustomUploadWizard
```

- 状态点：healthy 绿色脉冲、warning 黄色、error 红色、disabled 灰色。
- 频率标签：0 → 手动；1/4/6/12/24 → 每 N 小时。
- 今日数据量：`stats.sources.find(code).todayRecords`，没有则 0。
- 配置按钮：`custom_upload` 打开上传向导，其他打开配置弹窗。
- 禁用/启用、立即同步使用确认/加载态。
- 移动端：列表行 `grid-cols-1` 卡片，操作按钮换行。

### 7.5 `DataSourceCard.vue`

Props：`source: DataSource`, `mode: 'connected' | 'available'`。
Emits：`configure`, `toggle`, `sync`, `upload`。

- connected：状态点、频率、今日数据量、配置/禁用/立即同步按钮。
- available：描述、徽章、“配置”与“启用”按钮；`connectorAvailable=false` 时显示“待接入”，禁用启用/测试；`custom_upload` 显示“上传数据”。
- 图标/品牌色/描述来自 `SOURCE_META`。

### 7.6 `DataSourceConfigModal.vue`

Props：`source: DataSource | null`, `open: boolean`。
Emits：`close`, `saved`。

- Headless UI `Dialog` + `TransitionRoot`/`TransitionChild`。
- 动态字段：
  - `text` → input
  - `password` → type password + 眼睛切换，值以 `****` 结尾时显示“已保存”提示
  - `number` → number input min/max
  - `switch` → 自定义开关
- 同步频率 select：1h/4h/6h/12h/24h/手动(0)。
- “测试连接”：调用 `testConnection`，按钮 loading，显示成功/失败/耗时；`connectorAvailable=false` 时禁用。
- “保存”：调用 `updateConfig`，成功 toast + emit saved。
- “保存并启用”（仅 `connectorAvailable=true`）：先 `updateConfig`，再 `toggleSource(code, true)`；任一失败提示并保留弹窗。
- 表单不提交 `configSchema`；只提交 `config` 与 `syncIntervalHours`。

### 7.7 `SyncLogStream.vue`

Props：`initialLogs: SyncLog[]`。
内部：

- `logs` ref（初始 50 条，去重 by id，最多 50）。
- `useWebSocket`：
  ```ts
  const token = localStorage.getItem('marketai_token') || ''
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  const wsUrl = `${protocol}://${location.host}/ws/sync-logs?token=${encodeURIComponent(token)}`
  ```
- `onMessage` 解析 JSON，插入顶部，保留 50 条。
- 连接状态：连接中/已连接/已断开；断线自动重连（`autoReconnect`）。
- 日志行：时间、sourceName/sourceCode、状态 badge（success 绿、failed 红、partial/warning 黄）、recordsCount、message（errorMessage 或“同步完成”）。
- 空状态/加载骨架。

### 7.8 `CustomUploadWizard.vue`

Props：`open: boolean`。
Emits：`close`, `uploaded`。

- 项目选择器只加载当前管理员的非归档项目（草稿 + 活跃，排除归档）；没有项目时禁用上传并提示先创建项目。
- Headless UI `Dialog` + `TabGroup`（三步）。
- 步骤 1：项目选择（`projectApi.list({ page: 1, size: 100 })`，客户端过滤掉 `status=2` 归档项目）+ 拖拽上传区。
  - 接受 `.csv/.xlsx/.xls/.json`，≤10MB。
  - 显示文件名/大小；选择文件后自动进入步骤 2 并调用 `/custom/parse`。
- 步骤 2：列映射 select（keyword/value/date）；列来自 parse 结果的 `columns`；三者必须非空且互不相同。
- 步骤 3：预览（前 10 行按映射展示）+ 确认导入。
  - 调用 `uploadCustom`，`onProgress` 更新进度条。
  - 完成后显示 `totalRows/importedRows/skippedRows/invalidRows/errors`；成功后 emit `uploaded` 并刷新统计/日志。
  - 后端写入 `data_sync_logs`：`source=custom_upload`、`sync_type=manual`、`recordsCount=importedRows`，状态 success/partial/failed。
- 错误：文件过大/格式不支持/映射缺失/上传失败；保持当前步骤可重试。

### 7.9 路由与侧边栏

`router/index.ts` 增加：

```ts
{
  path: '/settings/datasources',
  name: 'datasource-settings',
  component: () => import('@/views/datasources/DataSourceView.vue'),
  meta: { title: '数据源管理', requiresAuth: true, requiresAdmin: true, breadcrumb: ['设置', '数据源管理'] },
}
```

- 路由守卫：`requiresAuth` 先检查登录；`requiresAdmin` 检查 `userStore.isAdmin`，非管理员 `next('/dashboard')` 并 toast warning。
- `stores/user.ts` 增加 `isAdmin = computed(() => !!userInfo.value?.isAdmin)`；登录/`fetchUserInfo` 写入。
- `MainLayout.vue` 在主导航增加“数据源”项，图标 `CircleStackIcon`/`ServerStackIcon`，仅 `userStore.isAdmin` 显示。

---

## 8. 兼容性与错误处理

- `UserInfo`/`LoginResponse` 新增字段是可选的；旧前端忽略；新前端使用。
- `DataSourceV2Controller` 改用 `AdminChecker` 不改变响应与错误码。
- `SyncLogger` 发布事件不影响现有调用；测试需要 mock `ApplicationEventPublisher`。
- `/ws/sync-logs` 只对管理员广播；普通用户即使连接也收不到日志（握手成功但不推送），避免租户信息泄露。
- WS 认证失败/断线显示状态，不阻塞页面；初始日志仍可用。
- 上传失败/部分成功展示错误统计；不自动关闭向导。
- `syncIntervalHours=0` 只在管理员配置面板出现；旧数据 1–168 不受影响。

---

## 9. 测试与验证

### 9.1 后端单测

- `AdminCheckerTest`：逗号分隔/trim/大小写/空邮箱/非管理员。
- `AuthServiceTest`（或现有认证测试）增补 `isAdmin` 填充；若没有合适测试类，至少覆盖 `AdminChecker`。
- `WebSocketAuthInterceptorTest`：管理员连接 `isAdmin=true`，普通用户 `false`；token 校验不变。
- `SyncLoggerTest`：`finish` 后发布 `SyncLogCreatedEvent`；事件携带日志。
- `SyncLogWebSocketHandlerTest`：只向 admin 会话发送；sourceCode/name 补齐；序列化/发送失败不影响。
- `DataSourceManagementServiceTest`：stats `today.records`/`SourceItem.todayRecords`；`syncIntervalHours=0` 合法。
- `CollectorSchedulerTest`：0 = 手动，不到期；1–24 正常。
- 默认 `mvn test` / `mvn package` 全绿。

### 9.2 前端验证

- `npm install @vueuse/core`（若网络不可达，使用本地兼容 composable 并报告）。
- `npm run build`：`vue-tsc` 类型检查 + Vite 构建必须通过。
- `npm run lint`：ESLint 通过（该命令会修改文件，先确认格式化范围）。
- 手动 smoke（若可启动）：登录管理员 → `/settings/datasources` → 统计/列表/配置弹窗/测试连接/日志 WS/自定义上传向导。
- 非管理员访问路由应被重定向，侧边栏不显示入口。
- 移动端宽度下列表为单列卡片。

---

## 10. 风险与降级

| 风险 | 处理 |
|---|---|
| `@vueuse/core` 无法安装（npm 不可达） | 先尝试安装；失败则用本地 `useWebSocket` 兼容 composable，保持相同 API，并在报告注明 |
| Vite/Nginx 未正确代理 WS | 增加 `/ws` proxy/Upgrade 配置；开发与生产分别验证 |
| WebSocket 日志泄露 | 只向 `isAdmin=true` 会话广播；普通用户连接不推送 |
| 管理员标识不一致 | 统一 `AdminChecker`；登录/me/WS 都使用同一来源 |
| `syncIntervalHours=0` 影响旧逻辑 | 调度器显式跳过 0；手动同步仍可用；补测试 |
| 配置 schema 与后端字段漂移 | schema 只覆盖已知字段；未知字段不出现在表单，保存时保留原 config |
| 页面/组件过大 | 按 `views/datasources` + `components/datasources` 拆分；单文件职责单一 |
| 上传向导没有项目上下文 | 增加项目选择器，默认加载用户非归档项目（草稿 + 活跃） |
| 实时日志在服务重启后丢失 | 初始日志走 `GET /sync-logs`；WS 只负责增量 |

---

## 11. 实现顺序

1. 后端管理员标识：`AdminChecker`、`UserInfo`/`LoginResponse`、`AuthServiceImpl`、`DataSourceV2Controller`、WS 拦截器 + 测试。
2. 后端统计/手动频率：`DataSourceStatsVO`/`DataSourceManagementService`、`CollectorScheduler` + 测试。
3. 后端实时日志：`SyncLogMessage`、`SyncLogCreatedEvent`、`SyncLogWebSocketHandler`、`SyncLogger`、`WebSocketConfig` + 测试。
4. 前端基础设施：`@vueuse/core`、`request.ts` v2 实例、Vite `/ws`、Nginx `/ws/`。
5. 前端类型/元数据/composable：`types/datasource.ts`、`utils/datasourceMeta.ts`、`useDataSources.ts`。
6. 组件：`DataSourceCard`、`DataSourceConfigModal`、`SyncLogStream`、`CustomUploadWizard`。
7. 页面/路由/侧边栏/用户 store。
8. 文档与验证：`docs/03-api-design.md`、`CLAUDE.md`、`mvn test`/`package`、`npm run build`。
