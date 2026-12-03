# 数据源管理前端与实时日志实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 实现管理员使用的 `/settings/datasources` 数据源管理页与 `/ws/sync-logs` 实时日志。

**Architecture:** 后端补管理员标识、`todayRecords`、`syncIntervalHours=0` 手动语义、`/ws/sync-logs` 事件型广播和自定义上传日志；前端在现有 Vue 3/Tailwind/Headless UI 体系上增加 v2 API 客户端、类型/元数据、`useDataSources` 与四个组件，最后接入页面、路由和侧边栏。

**Tech Stack:** Vue 3 + TypeScript + Vite 5 + Tailwind 3 + Pinia + Vue Router、Headless UI、Heroicons、`@vueuse/core`；后端 Spring Boot 3.2.3 + Java 21 + MyBatis-Plus。

**Spec:** `docs/superpowers/specs/2026-12-03-datasource-management-ui-design.md`

## Global Constraints

- 页面只对 `isAdmin=true` 的用户开放；`GET /datasources` 与 `GET /stats` 也改为管理员专属。
- 使用全局接口 `/api/v2/datasources`；`GET /my` 保持登录用户可用。
- `syncIntervalHours=0` 表示仅手动，调度器跳过 0；手动同步仍可用。
- 自定义上传只允许当前管理员自己的非归档项目（草稿 + 活跃，排除归档）；没有项目时向导禁用并提示。
- 自定义上传成功后写一条 `data_sync_logs`（`sync_type=manual`、`source=custom_upload`、`recordsCount=importedRows`）。
- `/ws/sync-logs` 只向 `isAdmin=true` 会话广播；普通用户连接不接收日志。
- 前端只新增 `@vueuse/core`；`@headlessui/vue`、`@heroicons/vue` 已存在。
- 不提交 `backend/src/main/resources/application.yml` 的 DeepSeek Key 改动、`1.md` 或 `.superpowers/`。
- 注释、UI 文案、文档中文；默认 `mvn test` 全绿；前端用 `npm run build` 与 `npm run lint` 验证。
- 本地提交、不 push（沿用用户此前授权）。

## Review Focus

- 非管理员直接调用 `GET /datasources`/`GET /stats` 或连接 `/ws/sync-logs` 必须被拒绝/收不到日志；测试覆盖。
- 未实现连接器（`connectorAvailable=false`）不能被启用或测试；前端禁用，后端仍抛 6002。
- `syncIntervalHours=0` 必须不进入定时调度，但手动同步可用；测试覆盖。
- 自定义上传必须校验项目归属、文件大小/行数/列数、列映射；部分失败/全部失败的状态与日志正确。
- WebSocket 断线重连、token 失效、代理未生效时页面不能崩溃；前端 build/lint 验证。
- 配置弹窗必须保留未修改的脱敏 API Key（不把 `****` 当明文保存）；后端已有 `dropMaskedEchoes`，前端只提交表单字段。

---

## File Structure

```text
backend/src/main/java/com/marketai/backend/
  common/AdminChecker.java                          新增
  vo/auth/UserInfo.java                             修改：isAdmin
  vo/auth/LoginResponse.java                        修改：isAdmin
  service/impl/AuthServiceImpl.java                 修改：isAdmin
  controller/DataSourceV2Controller.java            修改：AdminChecker + 读接口管理员校验
  ai/datasource/ws/WebSocketAuthInterceptor.java    修改：isAdmin 属性
  ai/datasource/ws/SyncLogWebSocketHandler.java     新增
  ai/datasource/ws/WebSocketConfig.java             修改：注册 /ws/sync-logs
  ai/datasource/dto/SyncLogMessage.java             新增
  ai/datasource/event/SyncLogCreatedEvent.java      新增
  ai/datasource/SyncLogger.java                     修改：发布事件
  ai/datasource/DataSourceManagementService.java    修改：todayRecords + 0 合法
  ai/datasource/CollectorScheduler.java             修改：跳过 0
  vo/datasource/DataSourceStatsVO.java              修改：Today.records / SourceItem.todayRecords
  service/impl/CustomDataSourceServiceImpl.java     修改：写同步日志
backend/src/test/java/com/marketai/backend/
  common/AdminCheckerTest.java                      新增
  ai/datasource/ws/WebSocketAuthInterceptorTest.java 修改
  ai/datasource/ws/SyncLogWebSocketHandlerTest.java 新增
  ai/datasource/SyncLoggerTest.java                 修改
  ai/datasource/DataSourceManagementServiceTest.java 修改
  ai/datasource/CollectorSchedulerTest.java         修改
  service/impl/CustomDataSourceServiceImplTest.java 修改

frontend/package.json                               修改：@vueuse/core
frontend/vite.config.ts                             修改：/ws proxy
frontend/nginx.conf                                 修改：/ws/ location
frontend/src/api/request.ts                         修改：v2 客户端
frontend/src/types/datasource.ts                    新增
frontend/src/types/auth.ts                          修改：isAdmin
frontend/src/utils/datasourceMeta.ts                新增
frontend/src/composables/useDataSources.ts          新增
frontend/src/components/datasources/DataSourceCard.vue            新增
frontend/src/components/datasources/DataSourceConfigModal.vue     新增
frontend/src/components/datasources/SyncLogStream.vue             新增
frontend/src/components/datasources/CustomUploadWizard.vue        新增
frontend/src/views/datasources/DataSourceView.vue                 新增
frontend/src/stores/user.ts                         修改：isAdmin + ensureUserInfo
frontend/src/router/index.ts                        修改：/settings/datasources
frontend/src/layouts/MainLayout.vue                 修改：管理员数据源入口
docs/03-api-design.md                               修改：v2 读接口权限、todayRecords、0=手动
CLAUDE.md                                           修改：前端数据源页与 WS 日志
```

---

### Task 1: 后端管理员标识与读接口权限

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/common/AdminChecker.java`
- Modify: `backend/src/main/java/com/marketai/backend/vo/auth/UserInfo.java`
- Modify: `backend/src/main/java/com/marketai/backend/vo/auth/LoginResponse.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/AuthServiceImpl.java`
- Modify: `backend/src/main/java/com/marketai/backend/controller/DataSourceV2Controller.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketAuthInterceptor.java`
- Test: `backend/src/test/java/com/marketai/backend/common/AdminCheckerTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/ws/WebSocketAuthInterceptorTest.java`

**Interfaces:**
```java
@Component
public class AdminChecker {
    public boolean isAdmin(String email);
    public boolean isAdmin(User user);
}
```
- `UserInfo` / `LoginResponse` 增加 `Boolean isAdmin`。
- `WebSocketAuthInterceptor.ATTR_IS_ADMIN = "isAdmin"`；认证成功后 `attributes.put(ATTR_IS_ADMIN, adminChecker.isAdmin(user))`。
- `DataSourceV2Controller` 注入 `AdminChecker`；删除私有 `adminEmails`/`isAdmin`；`listAll` 与 `stats` 增加 `checkAdmin(user)`；`syncLogs` 仍用 `adminChecker.isAdmin(user)`。

- [ ] **Step 1: 写失败测试**

`AdminCheckerTest`：
- `adminEmails="a@x.com, b@y.com"`；`a@x.com`、` b@y.com `、`b@y.com` 为 true；`c@x.com`、null、空串 false；大小写敏感。

`WebSocketAuthInterceptorTest`：
- 合法管理员 token → 握手成功，attributes 含 `userId=1` 与 `isAdmin=true`。
- 合法普通用户 → `isAdmin=false`。
- 原缺少 token/Redis 不一致用例保持通过。

- [ ] **Step 2: 运行失败**
`cd backend && mvn test -Dtest=AdminCheckerTest,WebSocketAuthInterceptorTest`

- [ ] **Step 3: 实现 AdminChecker、isAdmin 字段、AuthService、Controller、WS 拦截器。**

- [ ] **Step 4: 运行通过，并跑全量 `mvn test`。**

- [ ] **Step 5: Commit。**
只 stage 上述生产文件与测试；不 stage `application.yml`/`1.md`。

---

### Task 2: 今日数据量与手动频率

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/vo/datasource/DataSourceStatsVO.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceManagementService.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorScheduler.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/DataSourceManagementServiceTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorSchedulerTest.java`

**Interfaces:**
- `DataSourceStatsVO.Today` 增加 `long records`。
- `DataSourceStatsVO.SourceItem` 增加 `long todayRecords`。
- `DataSourceManagementService.stats`：今日日志按 sourceId 求 `recordsCount` 之和，填充 `Today.records` 与 `SourceItem.todayRecords`。
- `DataSourceManagementService` 的同步间隔下界改为 0；`0..168` 合法。
- `CollectorScheduler.isDue`：`syncIntervalHours == null || syncIntervalHours <= 0` 返回 false。

- [ ] **Step 1: 写失败测试**
  - stats 返回 `today.records` 与 `SourceItem.todayRecords` 正确。
  - `updateGlobalConfig` 接受 0，拒绝 -1/169。
  - `CollectorScheduler.isDue` 对 0 返回 false，手动源不触发。

- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过 + 全量测试。**
- [ ] **Step 5: Commit。**

---

### Task 3: `/ws/sync-logs` 实时日志

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/dto/SyncLogMessage.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/event/SyncLogCreatedEvent.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/SyncLogWebSocketHandler.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/SyncLogger.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/SyncLoggerTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/ws/SyncLogWebSocketHandlerTest.java`

**Interfaces:**
```java
public class SyncLogMessage {
    Long id; Long sourceId; String sourceCode; String sourceName;
    Long projectId; String syncType; String status;
    Integer recordsCount; String errorMessage; Integer durationMs;
    LocalDateTime startedAt; LocalDateTime completedAt;
}

public class SyncLogCreatedEvent {
    private final DataSyncLog log;
}

@Component
public class SyncLogWebSocketHandler extends TextWebSocketHandler {
    public SyncLogWebSocketHandler(ObjectMapper objectMapper, DataSourceMapper dataSourceMapper)
    @EventListener public void onSyncLogCreated(SyncLogCreatedEvent event)
    // afterConnectionEstablished/afterConnectionClosed
}
```
- `SyncLogger` 构造增加 `ApplicationEventPublisher`；`logMapper.insert(log)` 后 `publisher.publishEvent(new SyncLogCreatedEvent(log))`。
- Handler 监听事件：查 source 补 code/name；只向 `session.getAttributes().get(WebSocketAuthInterceptor.ATTR_IS_ADMIN) == Boolean.TRUE` 的会话发送；失败移除会话。
- `WebSocketConfig` 注册 `/ws/sync-logs`，复用 `WebSocketAuthInterceptor`。

- [ ] **Step 1: 写失败测试**
  - `SyncLoggerTest`：mock publisher，`finish` 后 verify 事件。
  - `SyncLogWebSocketHandlerTest`：admin 会话收到、普通会话不收；sourceCode/name 补齐；发送失败移除会话。
- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过 + 全量测试。**
- [ ] **Step 5: Commit。**

---

### Task 4: 自定义上传写同步日志

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/CustomDataSourceServiceImpl.java`
- Test: `backend/src/test/java/com/marketai/backend/service/impl/CustomDataSourceServiceImplTest.java`

**Interfaces:**
- `CustomDataSourceServiceImpl` 构造增加 `SyncLogger`。
- 在完成项目/源/映射校验后、批量写入前 `SyncLogger.SyncContext ctx = syncLogger.start(sourceId, projectId, "manual")`。
- 批量写入后：
  - `importedRows == totalRows` → `success`；
  - `importedRows > 0` 且有 invalid/skipped → `partial`；
  - `importedRows == 0 && totalRows > 0` → `failed`。
  - `syncLogger.finish(ctx, importedRows, status, errorMessage)`。
- 解析/映射失败不写日志。

- [ ] **Step 1: 写失败测试**
  - 成功上传 → `syncLogger.start`/`finish` 被调用，records=importedRows，status=success。
  - 部分非法/重复 → partial。
  - 全部非法 → failed。
  - 映射缺失 → 不调用 syncLogger。
- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过 + 全量测试。**
- [ ] **Step 5: Commit。**

---

### Task 5: 前端依赖、v2 客户端与 WS 代理

**Files:**
- Modify: `frontend/package.json`
- Modify: `frontend/src/api/request.ts`
- Modify: `frontend/vite.config.ts`
- Modify: `frontend/nginx.conf`

**Interfaces:**
- 新增 `v2get<T>(url, params?)`, `v2post<T>(url, data?, config?)`, `v2put<T>(url, data?)`, `v2upload<T>(url, formData, onProgress?)`；baseURL `/api/v2`，复用现有拦截器。
- `useWebSocket` 来源：优先 `@vueuse/core`；若 npm 安装失败，创建 `frontend/src/composables/useWebSocket.ts` 兼容实现，并在 `SyncLogStream` 中用该路径。

- [ ] **Step 1: 尝试安装依赖**
`cd frontend && npm install @vueuse/core`
若网络失败，记录并创建本地 `useWebSocket` 兼容 composable。

- [ ] **Step 2: 修改 `request.ts`**
抽出 `createClient(baseURL)`，保留 `get/post/put/del`；新增 v2 方法与 `v2upload`（`onUploadProgress`，不手动设置 Content-Type）。

- [ ] **Step 3: 修改 Vite/Nginx**
Vite `/ws` proxy + `ws: true`；Nginx `/ws/` location + Upgrade headers。

- [ ] **Step 4: 验证**
`cd frontend && npm run build` 通过（此时页面尚未新增，确保基础设施不破坏现有构建）。

- [ ] **Step 5: Commit。**

---

### Task 6: 前端类型与数据源元数据

**Files:**
- Create: `frontend/src/types/datasource.ts`
- Create: `frontend/src/utils/datasourceMeta.ts`

**Interfaces:**
- `DataSource`、`ConfigField`、`DataSourceStats`、`SourceStatsItem`、`SyncLog`、`TestResult`、`CustomParseResult`、`CustomUploadResult`（字段见设计 7.2）。
- `CATEGORY_META`：search/social/review/custom 的顺序、中文名、图标、色调。
- `SOURCE_META`：9 个 code 的 description、icon、brandColor、badge、configSchema；`custom_upload` 的 schema 为空，badge `自定义`。

- [ ] **Step 1: 实现类型与元数据。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: Commit。**

---

### Task 7: `useDataSources`

**Files:**
- Create: `frontend/src/composables/useDataSources.ts`

**Interfaces（见设计 7.3）：**
```ts
loadAll(): Promise<void>
updateConfig(code, config, syncIntervalHours): Promise<DataSource>
testConnection(code): Promise<TestResult>
toggleSource(code, enabled): Promise<DataSource>
triggerSync(code): Promise<string>
fetchLogs(size=50): Promise<SyncLog[]>
parseUpload(file): Promise<CustomParseResult>
uploadCustom(projectId, file, mapping, onProgress?): Promise<CustomUploadResult>
```
- `loadAll` 并行请求 `/datasources`、`/stats`、`/sync-logs?page=1&size=50`；合并 `SOURCE_META[code].configSchema`。
- 上传 mapping 传 `JSON.stringify(mapping)`。

- [ ] **Step 1: 实现。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: Commit。**

---

### Task 8: `DataSourceCard` 与 `SyncLogStream`

**Files:**
- Create: `frontend/src/components/datasources/DataSourceCard.vue`
- Create: `frontend/src/components/datasources/SyncLogStream.vue`

**Interfaces:**
- `DataSourceCard` props `{ source: DataSource; mode: 'connected'|'available' }`；emits `configure`、`toggle`、`sync`、`upload`。
  - connected：状态点（healthy 绿色脉冲/ warning 黄色 / error 红色 / disabled 灰色）、频率、今日数据量、配置/禁用/立即同步。
  - available：描述、徽章、配置/启用；`connectorAvailable=false` 显示“待接入”并禁用启用/测试；`custom_upload` 显示“上传数据”。
- `SyncLogStream` props `{ initialLogs: SyncLog[] }`：
  - 使用 `useWebSocket` 连接 `ws(s)://<host>/ws/sync-logs?token=...`；`autoReconnect`。
  - 新日志插到顶部、按 id 去重、最多 50 条。
  - 状态 badge：success 绿、failed 红、partial 黄；显示时间、sourceName/sourceCode、recordsCount、errorMessage。
  - 显示连接状态；无日志空状态。

- [ ] **Step 1: 实现两个组件。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: Commit。**

---

### Task 9: `DataSourceConfigModal`

**Files:**
- Create: `frontend/src/components/datasources/DataSourceConfigModal.vue`

**Interfaces:**
- Props `{ source: DataSource | null; open: boolean }`；emits `close`、`saved`。
- Headless UI `Dialog` + `TransitionRoot`/`TransitionChild`。
- 动态字段：text/password/number/switch；API Key `type=password` + 显示/隐藏；`****` 结尾显示“已保存”提示。
- 同步频率 select：1/4/6/12/24/0（手动）。
- 测试连接：loading + 成功/失败/耗时；`connectorAvailable=false` 禁用。
- 保存：`updateConfig(code, config, syncIntervalHours)`；保存并启用（仅 `connectorAvailable=true`）再调用 `toggleSource(code,true)`。
- 表单从 `{...source.config}` 开始，只覆盖 schema 字段，保留未知键。

- [ ] **Step 1: 实现。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: Commit。**

---

### Task 10: `CustomUploadWizard`

**Files:**
- Create: `frontend/src/components/datasources/CustomUploadWizard.vue`

**Interfaces:**
- Props `{ open: boolean }`；emits `close`、`uploaded`。
- Headless UI `Dialog` + `TabGroup`（三步）。
- 项目选择：`projectApi.list({ page: 1, size: 100 })`，客户端过滤掉 `status=2` 归档项目；无非归档项目时禁用上传并提示。
- 步骤 1：拖拽/选择 `.csv/.xlsx/.xls/.json`，≤10MB；自动调用 `parseUpload` 并进入步骤 2。
- 步骤 2：keyword/value/date 三个 select，必须非空且互不相同。
- 步骤 3：前 10 行映射预览 + 确认；`uploadCustom` 带 `onProgress`；显示 total/imported/skipped/invalid/errors；成功后刷新并关闭。
- 文件错误/映射错误/上传失败显示 toast，保持当前步骤。

- [ ] **Step 1: 实现。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: Commit。**

---

### Task 11: 页面、路由、侧边栏与用户 store

**Files:**
- Create: `frontend/src/views/datasources/DataSourceView.vue`
- Modify: `frontend/src/types/auth.ts`
- Modify: `frontend/src/stores/user.ts`
- Modify: `frontend/src/router/index.ts`
- Modify: `frontend/src/layouts/MainLayout.vue`

**Interfaces:**
- `DataSourceView`：
  - PageHeader + 4 统计卡片（已接入/今日同步条数/数据质量/异常数）。
  - 已连接按 category 分组；桌面行/移动单列卡片；使用 `DataSourceCard mode="connected"`。
  - 可用网格 `DataSourceCard mode="available"`。
  - `SyncLogStream :initial-logs="logs"`。
  - `DataSourceConfigModal` 与 `CustomUploadWizard`。
  - 加载态/空态/错误 toast。
- `stores/user.ts`：`isAdmin` computed；`ensureUserInfo()`（token 有但 userInfo 缺/isAdmin 未定义时 `/auth/me`）；login 写入 isAdmin。
- 路由 `/settings/datasources`，meta `requiresAdmin`；守卫先 `ensureUserInfo` 再判断，非管理员回 `/dashboard` 并 toast warning。
- `MainLayout` 主导航增加“数据源”（`CircleStackIcon`/`ServerStackIcon`），仅 `userStore.isAdmin` 显示。

- [ ] **Step 1: 实现页面/路由/store/sidebar。**
- [ ] **Step 2: `npm run build` 通过。**
- [ ] **Step 3: `npm run lint` 通过（如会修改文件，先确认范围）。**
- [ ] **Step 4: Commit。**

---

### Task 12: 文档与全量验证

**Files:**
- Modify: `docs/03-api-design.md`
- Modify: `CLAUDE.md`

- [ ] **Step 1: 更新 `docs/03-api-design.md`**
  - `GET /datasources`、`GET /stats` 标注管理员；
  - `today.records` / `SourceItem.todayRecords`；
  - `syncIntervalHours=0` 手动；
  - `/ws/sync-logs` 管理员专属消息示例；
  - 前端页面路径与数据源配置字段说明。
- [ ] **Step 2: 更新 `CLAUDE.md`**：管理员数据源页、`/ws/sync-logs`、`@vueuse/core`、`syncIntervalHours=0`、上传日志。
- [ ] **Step 3: 后端全量验证**
`cd backend && mvn test` + `mvn package`。
- [ ] **Step 4: 前端验证**
`cd frontend && npm run build`；`npm run lint`。
- [ ] **Step 5: 手动 smoke（环境允许时）**
  - 管理员登录 → `/settings/datasources`；
  - 统计/列表/配置弹窗/测试连接/启用/禁用；
  - 非管理员无法进入；
  - 日志 WS 连接与断线重连；
  - 自定义上传三步。
- [ ] **Step 6: Commit**（只 stage 文档；不 stage `application.yml`/`1.md`）。

---

## 实现注意事项

- 后端不引入新依赖；前端只新增 `@vueuse/core`。
- `SyncLogger` 事件是同步发布；WS 发送失败不能影响采集。
- 日志只推给管理员会话；聚合/项目级进度逻辑不变。
- 所有 v2 请求走新 `v2` 客户端，不修改现有 v1 API 调用。
- 配置弹窗提交 `{...source.config, ...schemaFields}`，不提交 `configSchema`。
- 上传向导只加载当前管理员自己的非归档项目（草稿 + 活跃，排除归档）。
- 图表/卡片沿用现有 Tailwind 主题变量与 `AppCard`/`AppButton`/`AppBadge` 风格。
