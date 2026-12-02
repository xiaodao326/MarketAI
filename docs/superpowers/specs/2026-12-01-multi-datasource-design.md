# MarketAI 多数据源管理体系（Phase 2）设计文档

- 日期：2026-12-01
- 状态：待审批
- 范围：后端 `ai/datasource` 模块扩展、`/api/v2/datasources` 接口、数据库迁移、配置示例、单元测试
- 不在范围：前端页面、Excel/PDF/PPT 导出、爬虫 SDK 接入（Google Trends / Twitter / G2 等真实 API 仍为后续工作）

---

## 1. 背景与目标

Phase 1 只有 `baidu_index`、`weibo` 两个连接器，采集由全局每 6 小时 cron 驱动，没有数据源配置、用户级开关、健康状态、同步日志和来源追踪。

目标：

1. 建立全局数据源配置与用户级配置，支持按用户覆盖 API Key 等参数。
2. 每个数据源可独立启停、配置同步间隔。
3. 健康监控：连续失败自动标记异常并按档位降频，恢复后自动复位。
4. 同步可观测：每次同步写入日志，记录耗时、条数、失败原因。
5. 数据可追溯：`trend_data` 增加 `source_id`、原始数据、可信度。
6. 失败隔离：任意数据源异常不影响其他源、不影响主流程。
7. 敏感配置 AES-256-GCM 加密存储，接口返回脱敏。
8. 通过 WebSocket 推送同步进度，为后续前端实时展示预留能力。

---

## 2. 非目标

- 不实现 Google Trends、Twitter、G2、App Store、Reddit、知乎、自定义上传的真实采集逻辑。它们先注册配置，默认禁用；没有连接器时不允许启用。
- 不做前端页面和前端依赖升级。
- 不引入 XXL-JOB、Jsoup、POI、iText、XSLF。本任务只新增 `spring-boot-starter-websocket`。
- 不做 AES 密钥轮换。密文带版本前缀 `enc:v1:`，为未来轮换留出空间。
- 不处理历史 `trend_data` 的 `source_id` 回填。历史行保持 `NULL`，统计时忽略。

---

## 3. 现状与约束

| 项 | 现状 | 本设计如何处理 |
|---|---|---|
| Java 版本 | 实际为 Java 21 | 沿用 21，不降级 |
| Phase 2 依赖 | `pom.xml` 中不存在 | 只加 `spring-boot-starter-websocket` |
| 逻辑删除/自动填充 | `logic-delete-field: deleted` 没有对应列，也没有 `MetaObjectHandler` | 新表不加 `deleted`，时间戳用数据库默认值 |
| 连接器 | 只有 `baidu_index`、`weibo` | 注册中心允许「有配置、无连接器」 |
| 连接器接口 | `fetch()` / `healthCheck()` 不接收配置 | 增加带 `Map<String,Object> config` 的 default 重载 |
| 调度 | 全局 `0 0 */6 * * *` | 改为 60 秒 tick + 按源判断是否到期 |
| 同步日志 | 无 | 每次同步写一条 `data_sync_logs` |
| `trend_data.project_id` | NOT NULL | 采集必须带项目上下文；规范中的 `collectFromSource(code, keywords)` 无法直接写库，改为项目感知签名 |
| MySQL 8 | 不支持 `CREATE INDEX IF NOT EXISTS` | 迁移脚本沿用现有存储过程的幂等写法 |
| 响应格式 | `Result<T>`，成功 `code=0` | 保持一致 |
| 测试风格 | 纯 Mockito，不启动 Spring 上下文 | 保持一致 |

---

## 4. 关键决策

### 4.1 用户级配置按项目所有者生效（已由用户确认）

定时/手动采集每个项目时，读取项目 owner 的用户配置：

- 有效启用 = 全局 `data_sources.enabled` 为 true，且该用户没有配置行或配置行 `enabled=true`。
- 有效配置 = 全局 `config` 解密后，用用户 `custom_config` 做浅合并（用户值覆盖全局同名键）。
- 没有用户配置行时回退到全局默认。
- 用户 `custom_config` 只允许敏感凭据键（`ConfigCryptoService.isSensitiveKey`）；`base_url` 等非敏感键在写入时拒绝（6003），在 `resolve` 时忽略并记 WARN，防止租户借配置覆盖连接目标触发 SSRF。

### 4.2 连接器通过重载接收配置

```java
public interface DataSourceConnector {
    String getSourceName();
    List<TrendDataPoint> fetch(String keyword, LocalDate start, LocalDate end);

    default List<TrendDataPoint> fetch(String keyword, LocalDate start, LocalDate end,
                                       Map<String, Object> config) {
        return fetch(keyword, start, end);
    }

    boolean healthCheck();

    default boolean healthCheck(Map<String, Object> config) {
        return healthCheck();
    }
}
```

- 连接器保持无状态单例，配置每次调用传入，避免并发串配置。
- 现有 `BaiduIndexConnector` 不改；`WeiboHotConnector` 覆盖 `fetch(..., config)` 和 `healthCheck(config)`，允许用 `base_url` 覆盖默认地址，作为配置生效的示范。

### 4.3 调度：单 tick + 按源判断到期

- `@Scheduled(fixedDelay = 60_000)` 查询所有 `enabled=true` 的源。
- 到期条件：`last_sync_at == null || last_sync_at + 有效间隔 <= now`。
- 有效间隔 = `sync_interval_hours × 2^降频档位`，上限 24 小时。
- 同一源用内存中的 `running` 标记防止重叠执行。
- 移除原 6 小时 cron 和启动时立即全量采集；启动后 60 秒内 tick 会自然触发（`last_sync_at` 为空即到期）。

### 4.4 健康检查与降频

- `@Scheduled(fixedRateString = "${marketai.datasource.health-check-interval-ms:300000}")`，默认 5 分钟。
- 只检查 `enabled=true` 的源；禁用源跳过。
- 连续失败计数放内存 `ConcurrentHashMap<Long, AtomicInteger>`，成功一次清零。
- 状态流转：
  - 连续失败 1-2 次：`status=warning`。
  - 连续失败达到 3 次：`status=error`。降频档位 = `min(failureCount / 3, 2)`，即最多 4 倍间隔、24 小时封顶。
  - 任意一次成功：计数清零，`status=healthy`。
- 只有**源级全量同步**（`collectSourceForAllProjects`）才把结果计入全局健康计数器：最终失败时 `HealthChecker.recordFailure(sourceId)` 只记一次，成功时 `recordSuccess(sourceId)`。项目级采集（`collectFromSource`）只写同步日志，不改变全局健康状态，避免单个用户的项目失败拉低所有租户共享的源健康度。
- 源没有连接器时视为失败并记录 `error`；默认配置中未实现的数据源即使配置为启用，初始化时也只落库为 `disabled`，不会进入检查。
- 源级采集中若连接器缺失，会先推进 `last_sync_at` 再返回，避免 60 秒调度把它当作「从未同步」而反复触发。
- 状态变化写应用日志。外部通知不在本次范围。

### 4.5 WebSocket 使用原生 Handler

- 路径：`/ws/datasource-sync?token=<JWT>`。
- 握手拦截器校验 JWT 签名、Redis 中的 token 一致性、用户状态；通过后把 `userId` 写入会话属性。
- 推送按归属路由：
  - 项目级事件（含 `projectId`/`keyword`）只推送给项目所有者：`broadcastToUser(project.getUserId(), msg)`。
  - 源级聚合事件（`sync_started`/`sync_completed`/`sync_failed`，`keyword` 和 `projectId` 均为 null）才 `broadcast` 给所有已认证连接；处理器对包含 `keyword`/`projectId` 的「聚合广播」直接丢弃并记 WARN，防止越权推送。
- `SecurityConfig` 放行 `/ws/**`，由握手拦截器负责认证。
- 已知取舍：token 出现在查询串中可能进入访问日志；后续可改为 `Sec-WebSocket-Protocol` 或首帧认证。

### 4.6 补充用户级配置写入接口

规范只给了 `GET /api/v2/datasources/my`，用户无法保存自己的 Key。新增：

```http
PUT /api/v2/datasources/{code}/my
```

写入语义（部分更新）：

- `customConfig == null` 保留已存配置（新行为空对象）；`enabled == null` 保留已存值（新行默认启用）。
- 提交值只允许敏感凭据键，出现 `base_url` 等非敏感键返回 6003。
- 敏感值以 `****` 结尾视为脱敏回显，不覆盖已存真实密钥（全局配置更新同样适用）。
- 更新只写 `id` + 变更字段，`updated_at` 由数据库自动刷新。

### 4.7 与规范的两处刻意偏差

1. `collectFromSource(String sourceCode, List<String> keywords)` 改为项目感知方法：
   ```java
   void collectFromSource(String sourceCode, Long projectId, List<String> keywords, String syncType);
   ```
   原因：`trend_data.project_id` 为 NOT NULL，没有项目上下文无法落库。全量同步由 `collectSourceForAllProjects(code)` 遍历活跃项目实现。
2. 同步日志在同步结束时写入一条完整记录，而不是开始时插入一条、结束时更新。原因：规范允许的 `status` 只有 `success/failed/partial`，没有 `pending/running`。`started_at` 和 `completed_at` 仍完整记录。

---

## 5. 数据库设计

### 5.1 新表

#### `data_sources`

```sql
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
```

#### `data_source_user_config`

```sql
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
```

#### `data_sync_logs`

```sql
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
```

### 5.2 `trend_data` 新增列

| 列 | 类型 | 说明 |
|---|---|---|
| `source_id` | BIGINT NULL | 外键到 `data_sources.id`，`ON DELETE SET NULL` |
| `raw_data` | JSON NULL | 原始数据备份 |
| `confidence` | DECIMAL(3,2) NULL | 可信度 0-1 |

不修改现有唯一索引 `uk_trend_data` 的列定义（`source` 字符串仍参与去重）。`source_id` 外键会自动创建索引。

索引建前去重：旧 MySQL 8 库可能从未成功创建 `uk_trend_data`，存在重复行。迁移在建唯一索引前先执行：

```sql
DELETE t1 FROM trend_data t1
JOIN trend_data t2
  ON t1.id > t2.id
 AND t1.project_id = t2.project_id
 AND LEFT(t1.keyword, 50) = LEFT(t2.keyword, 50)
 AND t1.source = t2.source
 AND t1.metric_type = t2.metric_type
 AND t1.data_date = t2.data_date;
```

按 `LEFT(keyword, 50)` 判重与 `keyword(50)` 前缀唯一索引保持一致，每组保留 id 最小的一行。`init.sql` 在建索引前执行同样的去重（空表上无副作用）。`data_sync_logs` 额外增加 `idx_dsl_started (started_at)`。

### 5.3 迁移脚本

文件：`backend/src/main/resources/db/migrations/2026-12-01-multi-datasource.sql`

- 新表使用 `CREATE TABLE IF NOT EXISTS`。
- `trend_data` 加列复用现有 `add_column_if_not_exists` 存储过程。
- 外键新增使用 `add_fk_if_not_exists` 存储过程（检查 `INFORMATION_SCHEMA.TABLE_CONSTRAINTS`）。
- 索引新增使用 `add_index_if_not_exists` 存储过程；建 `uk_trend_data` 前先按上文删除重复行，因此可在有历史脏数据的旧库上执行成功。
- `data_sync_logs` 的 `idx_dsl_started` 同样通过存储过程补齐（旧表已存在时 `CREATE TABLE IF NOT EXISTS` 不会加索引）。
- 脚本可重复执行，不依赖 `continue-on-error`。

### 5.4 `init.sql` 同步更新

为全新数据库保留可用的初始化路径：

- 在 `trend_data` 之前创建 `data_sources`。
- 修改 `trend_data` 的 `CREATE TABLE`，加入三列和外键。
- 在 `trend_data` 之后创建 `data_source_user_config`、`data_sync_logs`。
- 已有数据库不会被 `init.sql` 修改，必须手动执行迁移脚本。此行为与现有 `competitor_reports` 迁移一致。

### 5.5 默认数据

不写在 SQL 里。应用启动时由 `DataSourceRegistry` 按 `application.yml` 的 `marketai.datasource.sources` 补齐缺失行，不覆盖已有行。

默认 9 个数据源：

| code | name | category | 默认 enabled | 连接器 |
|---|---|---|---|---|
| `google_trends` | Google Trends | search | false | 无 |
| `baidu_index` | 百度指数 | search | true | 有（Mock） |
| `weibo` | 微博热搜 | social | true | 有 |
| `twitter` | Twitter / X | social | false | 无 |
| `reddit` | Reddit | social | false | 无 |
| `zhihu` | 知乎 | social | false | 无 |
| `g2` | G2 | review | false | 无 |
| `app_store` | App Store | review | false | 无 |
| `custom_upload` | 自定义上传 | custom | false | 无 |

---

## 6. 后端结构

```text
ai/datasource/
├── DataSourceConnector.java            修改：增加 config 重载
├── CollectorService.java               修改：按源/项目采集、重试、信号量、日志、进度
├── CollectorScheduler.java             修改：60 秒 tick，按到期时间触发
├── CollectorQueue.java                 修改：写入 source_id/raw_data/confidence
├── SyncLogger.java                     新增：同步日志与统计
├── DataSourceManagementService.java    新增：配置 CRUD、脱敏、有效配置解析、统计
├── dto/
│   ├── TrendDataPoint.java             修改：sourceId/rawData/confidence
│   ├── ResolvedSource.java             新增：解析后的源+连接器+配置+启用状态
│   └── SyncProgressMessage.java        新增：WebSocket 进度消息
├── registry/
│   ├── DataSourceConfig.java           新增：@ConfigurationProperties
│   └── DataSourceRegistry.java         新增：连接器索引 + 启动补齐默认配置
├── health/
│   └── HealthChecker.java              新增：5 分钟健康检查 + 连续失败计数
├── crypto/
│   └── ConfigCryptoService.java        新增：AES-256-GCM 加解密、敏感字段识别、脱敏
└── ws/
    ├── WebSocketConfig.java            新增：注册 `/ws/datasource-sync`
    ├── WebSocketAuthInterceptor.java   新增：JWT + Redis 校验
    └── SyncProgressWebSocketHandler.java 新增：广播进度

entity/
├── DataSourceInfo.java                 新增：data_sources
├── DataSourceUserConfig.java           新增：data_source_user_config
└── DataSyncLog.java                    新增：data_sync_logs

mapper/
├── DataSourceMapper.java               新增
├── DataSourceUserConfigMapper.java     新增
├── DataSyncLogMapper.java              新增
└── TrendDataMapper.java                修改：平均可信度查询

controller/
└── DataSourceV2Controller.java         新增：/api/v2/datasources

dto/datasource/                         新增：请求体
vo/datasource/                          新增：响应体
```

### 6.1 实体字段

```java
// DataSourceInfo
Long id; String code; String name; String category;
Boolean enabled; Integer syncIntervalHours;
String config;                 // JSON 字符串，Service 手动解析
String status;
LocalDateTime lastHealthCheckAt; LocalDateTime lastSyncAt;
LocalDateTime createdAt; LocalDateTime updatedAt;

// DataSourceUserConfig
Long id; Long userId; Long sourceId;
Boolean enabled; String customConfig;
LocalDateTime createdAt; LocalDateTime updatedAt;

// DataSyncLog
Long id; Long sourceId; Long projectId;
String syncType; String status;
Integer recordsCount; String errorMessage; Integer durationMs;
LocalDateTime startedAt; LocalDateTime completedAt;
```

`TrendData` 增加：

```java
private Long sourceId;
private String rawData;         // JSON 字符串
private BigDecimal confidence;
```

`TrendDataPoint` 增加同名字段。

### 6.2 连接器注册中心

`DataSourceRegistry`：

- 构造时把 `List<DataSourceConnector>` 收敛为 `Map<String, DataSourceConnector>`，key 为 `getSourceName()`。
- 实现 `ApplicationRunner`，在应用启动后查询已有 code，按 `DataSourceConfig.sources` 补齐缺失行。数据库异常只记日志，不阻断启动。
- 提供 `Optional<DataSourceConnector> getConnector(String code)`、`Map<String, DataSourceConnector> getAllConnectors()`、`boolean hasConnector(String code)`。
- 默认行初始化：
  - `enabled = defaults.enabled && hasConnector(code)`：没有连接器的源默认落库为禁用，并记 WARN。
  - `status = enabled ? "healthy" : "disabled"`
  - `config = JSON(encryptSensitive(defaults.config))`：默认配置中的敏感字段加密后入库。
  - 每条缺失记录单独 try/catch，单条失败不阻断其余记录的补齐。
  - `created_at/updated_at` 交给数据库默认值。

### 6.3 有效配置解析

`DataSourceManagementService.resolve(String code, Long userId)`：

1. 按 code 查 `data_sources`，不存在返回 empty。
2. `userId != null` 时查 `data_source_user_config`。
3. `enabled = source.enabled && (userConfig == null || userConfig.enabled)`。
4. `config = decryptSensitive(global.config)`，若用户 `custom_config` 非空则先过滤为仅敏感键再浅合并覆盖（非敏感键记 WARN 并忽略）；解密失败抛 6005。
5. 连接器从 `DataSourceRegistry` 获取，可能为空。

返回 `ResolvedSource`，调用方自行决定「禁用/无连接器」时跳过还是报错。

### 6.4 采集流程

`CollectorScheduler`（每 60 秒）：

1. 查询 `enabled=true` 的源。
2. 对每个源计算有效间隔；未到期跳过。
3. 已到期且没有运行中的同源任务时，用虚拟线程启动 `collectSourceForAllProjects(code, "scheduled")`。
4. `last_sync_at` 在开始时更新，避免 tick 重复触发。

`collectSourceForAllProjects(String code, String syncType)`：

1. `Semaphore(5)` 获取许可（`marketai.datasource.sync-semaphore-permits`）。
2. 查询 `status=1` 的活跃项目。
3. 创建同步上下文（开始时间、进度总数、失败计数）。
4. 逐个项目：
   - 用项目 owner 解析有效配置；禁用或无连接器则跳过（无连接器记一条错误原因）。
   - 逐个关键词调用 `fetch(keyword, start, end, config)`。
   - 单次调用失败重试 2 次（共 3 次，指数退避 1s/2s）。
   - 成功的 `TrendDataPoint` 填充 `projectId`、`sourceId`，`confidence` 为空时默认 `1.00`，推入 `CollectorQueue`。
   - 推送 WebSocket 进度。
5. 汇总状态：全部成功 `success`，部分成功 `partial`，全部失败 `failed`；无项目或无关键词视为 `success` 且 0 条。
6. 调 `SyncLogger.finish(...)` 写日志；同步成功调用 `HealthChecker.recordSuccess(sourceId)`，最终失败调用 `recordFailure(sourceId)`；更新 `last_sync_at`；广播完成消息；释放许可（在 `finally` 中）。

`collectForProject(Long projectId)`（保留 v1 行为）：

- 查询项目，按所有者解析所有启用源，逐个调用项目级采集。

`collectFromSource(String code, Long projectId, List<String> keywords, String syncType)`：

- 项目级单源采集，获取信号量许可，写带 `project_id` 的同步日志。
- 只写日志与推送项目所有者，不调用 `HealthChecker`，避免单项目结果污染全局源健康。
- 源级连接器缺失时，`collectSourceForAllProjects` 也会推进 `last_sync_at` 后返回。

失败隔离：每个源、每个项目、每个关键词的异常都在本地捕获；单点失败不影响其他项目/源。

微博热搜采集语义：按日拉取快照。只有「一个日期都没成功」才抛 `IllegalStateException`，交给重试/日志/健康检查；部分日期失败保留成功日期的数据；全部成功但没有关键词命中返回 0 值记录（属于正常结果）。`base_url` 会被补齐结尾 `/` 后再拼接日期文件。

### 6.5 同步日志与统计

`SyncLogger`：

```java
public SyncContext start(Long sourceId, Long projectId, String syncType); // 只记录开始时间
public void finish(SyncContext ctx, int records, String status, String errorMessage);
public Page<DataSyncLog> getRecentLogs(int page, int size, Long sourceId, Long projectId, String status);
public SourceStats getSourceStats(Long sourceId, int days);
```

`SourceStats` 包含：总次数、成功/失败/部分成功次数、成功率、总条数、平均耗时、平均可信度。

统计接口不逐条扫描全表：

- `data_sync_logs` 按时间范围查询后在 Java 聚合（单源 7 天量级可控）。
- 平均可信度由 `TrendDataMapper.xml` 的 `AVG(confidence)` 查询。

---

## 7. 加密与脱敏

### 7.1 算法与格式

- `AES/GCM/NoPadding`，256 位密钥，12 字节随机 IV，128 位认证标签。
- 密文格式：`enc:v1:` + Base64(IV ‖ ciphertext)。
- 非 `enc:v1:` 前缀的值按明文处理，兼容手工写入的旧配置。

### 7.2 密钥来源

```yaml
marketai:
  datasource:
    encryption-key: ${DATASOURCE_ENCRYPTION_KEY:}
```

- `DATASOURCE_ENCRYPTION_KEY` 为 Base64 编码的 32 字节密钥。
- 空值行为：
  - `prod` profile：启动失败，避免生产环境静默存明文。
  - 非 `prod`：使用固定的开发密钥并打印 WARN，保证本地可运行。
- 单元测试直接构造服务并传入测试密钥。

生成示例：

```bash
openssl rand -base64 32
```

### 7.3 敏感字段识别

递归遍历配置 Map/List，key 匹配以下正则的值视为敏感：

```text
(?i).*(api[_-]?key|access[_-]?key|secret|token|password).*
```

- 写入：敏感值加密；非敏感值原样；空字符串保持 `""`，不加密。
- 内部读取：解密后使用。
- API 返回：解密后脱敏。
- 脱敏规则：长度 ≤ 4 返回 `****`，否则保留前 4 位 + `****`；空字符串原样返回。
- 解密失败时返回 `****`，不抛异常、不泄露密文。
- 回显处理：写接口收到以 `****` 结尾的敏感值时视为未修改，保留服务端已存真实值。
- 用户级配置只接受敏感键，拒绝覆盖连接参数（`base_url` 等）。

---

## 8. API 设计

基础路径：`/api/v2/datasources`

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/` | 登录用户 | 所有数据源及状态，`config` 脱敏 |
| GET | `/my` | 登录用户 | 当前用户的数据源配置与有效启用状态 |
| PUT | `/{code}/config` | 管理员 | 更新全局配置、同步间隔 |
| PUT | `/{code}/my` | 登录用户 | 新增/更新当前用户配置（补充接口） |
| POST | `/{code}/test` | 管理员 | 用全局配置测试连通性，返回健康状态和耗时 |
| POST | `/{code}/enable` | 管理员 | 启用/禁用；无连接器时禁止启用 |
| POST | `/{code}/sync` | 登录用户 / 管理员 | 带 `projectId` 时校验归属；不带时仅管理员可全量同步 |
| GET | `/sync-logs` | 登录用户 / 管理员 | 分页日志；管理员看全部，普通用户只看自己项目的 |
| GET | `/stats` | 登录用户 | 全局统计（今日同步、成功率、平均可信度、异常源） |

### 8.1 请求/响应

```http
PUT /api/v2/datasources/{code}/config
{
  "config": { "base_url": "https://...", "api_key": "..." },
  "syncIntervalHours": 6
}
```

```http
PUT /api/v2/datasources/{code}/my
{
  "enabled": true,
  "customConfig": { "api_key": "..." }
}
```

```http
POST /api/v2/datasources/{code}/enable
{ "enabled": true }
```

```http
POST /api/v2/datasources/{code}/sync?projectId=123
```

```http
GET /api/v2/datasources/sync-logs?page=1&size=20&sourceId=1&status=failed
```

分页响应沿用项目列表风格：

```json
{
  "code": 0,
  "message": "success",
  "data": {
    "records": [],
    "total": 0,
    "page": 1,
    "size": 20,
    "pages": 0
  }
}
```

`DataSourceVO`：

```json
{
  "id": 1,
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
```

`UserDataSourceVO` 额外包含：`userEnabled`、`hasCustomConfig`、`customConfig`（脱敏）、`effectiveEnabled`。

`DataSourceStatsVO`：

```json
{
  "enabledSourceCount": 2,
  "errorSourceCount": 0,
  "today": { "syncs": 12, "success": 10, "failed": 2 },
  "last7Days": { "successRate": 0.83, "records": 1234, "avgConfidence": 0.91 },
  "sources": [
    { "code": "baidu_index", "status": "healthy", "lastSyncAt": "...", "todaySyncs": 6, "avgConfidence": 0.60 }
  ]
}
```

### 8.2 错误码

在 `ResultCode` 增加 6xxx 段：

| 码 | 含义 |
|---|---|
| 6001 | 数据源不存在 |
| 6002 | 数据源连接器未实现 |
| 6003 | 数据源配置不合法 |
| 6004 | 该数据源正在同步 |
| 6005 | 配置加解密失败 |
| 6006 | 数据源已禁用 |

所有业务异常继续通过 `BusinessException` + `GlobalExceptionHandler` 返回 HTTP 200 + 非 0 code。

### 8.3 权限实现

沿用 `marketai.admin.emails` 的逗号分隔邮箱列表。新 Controller 内实现私有的 `checkAdmin`，与 `LLMController` 保持一致，不重构现有代码。

---

## 9. WebSocket

- 端点：`/ws/datasource-sync`
- 连接：`ws://host/ws/datasource-sync?token=<JWT>`
- 握手校验：
  1. `JwtUtils.validateToken(token)`
  2. Redis `token:{userId}` 与 token 一致
  3. 用户存在且 `status != 0`
  4. 把 userId 放入 session attributes
- 消息格式：

```json
{
  "type": "sync_progress",
  "sourceCode": "weibo",
  "projectId": 123,
  "keyword": "AI客服",
  "processed": 3,
  "total": 12,
  "status": "running",
  "message": null,
  "timestamp": "2026-12-01T10:00:00"
}
```

- 事件：`sync_started`、`sync_progress`、`sync_completed`、`sync_failed`。
- 路由规则：含 `projectId`/`keyword` 的项目级事件只发给项目所有者（按握手写入的 `userId` 会话属性过滤）；`keyword`/`projectId` 均为 null 的源级聚合事件才广播给全部连接。
- 发送失败只移除会话并记 debug 日志，不影响采集。
- 无订阅者时不产生额外开销。

`SecurityConfig` 增加：

```java
.requestMatchers("/ws/**").permitAll()
```

---

## 10. 配置示例

### 10.1 `application.yml`

```yaml
marketai:
  datasource:
    health-check-interval-ms: 300000
    sync-semaphore-permits: 5
    encryption-key: ${DATASOURCE_ENCRYPTION_KEY:}
    sources:
      - code: google_trends
        name: Google Trends
        category: search
        enabled: false
        sync-interval-hours: 6
        config:
          base_url: https://trends.google.com
          api_key: ${GOOGLE_TRENDS_API_KEY:}
      - code: baidu_index
        name: 百度指数
        category: search
        enabled: true
        sync-interval-hours: 6
        config:
          base_url: https://index.baidu.com
      - code: weibo
        name: 微博热搜
        category: social
        enabled: true
        sync-interval-hours: 6
        config:
          base_url: https://raw.githubusercontent.com/justjavac/weibo-trending-hot-search/master/raw/
      - code: twitter
        name: Twitter / X
        category: social
        enabled: false
        sync-interval-hours: 6
        config:
          base_url: https://api.twitter.com/2
          api_key: ${TWITTER_API_KEY:}
      - code: reddit
        name: Reddit
        category: social
        enabled: false
        sync-interval-hours: 6
        config:
          base_url: https://www.reddit.com
      - code: zhihu
        name: 知乎
        category: social
        enabled: false
        sync-interval-hours: 6
        config:
          base_url: https://www.zhihu.com
      - code: g2
        name: G2
        category: review
        enabled: false
        sync-interval-hours: 12
        config:
          base_url: https://data.g2.com/api/v1
          api_key: ${G2_API_KEY:}
      - code: app_store
        name: App Store
        category: review
        enabled: false
        sync-interval-hours: 12
        config:
          base_url: https://itunes.apple.com
      - code: custom_upload
        name: 自定义上传
        category: custom
        enabled: false
        sync-interval-hours: 24
        config: {}
```

原 `marketai.datasource.collect-interval-hours` 删除，由 per-source 配置取代。

### 10.2 环境变量

`docker/.env.example` 增加：

```bash
# ── 数据源配置加密密钥 (Base64 编码的 32 字节) ──
# 生成: openssl rand -base64 32
DATASOURCE_ENCRYPTION_KEY=

# 可选: 各数据源 API Key
GOOGLE_TRENDS_API_KEY=
TWITTER_API_KEY=
G2_API_KEY=
```

`docker/docker-compose.yml` 的 `backend.environment` 增加：

```yaml
DATASOURCE_ENCRYPTION_KEY: ${DATASOURCE_ENCRYPTION_KEY}
GOOGLE_TRENDS_API_KEY: ${GOOGLE_TRENDS_API_KEY:-}
TWITTER_API_KEY: ${TWITTER_API_KEY:-}
G2_API_KEY: ${G2_API_KEY:-}
```

---

## 11. 测试计划

全部为 Mockito 单元测试，不启动 Spring 上下文、不依赖 MySQL/Redis。

### 11.1 `ConfigCryptoServiceTest`

- 加密后以 `enc:v1:` 开头，且不等于明文。
- 解密还原原文。
- 同一明文加密两次密文不同（随机 IV）。
- 明文输入（无前缀）原样返回。
- 嵌套 Map/List 中 `api_key`、`secret`、`password` 被加密，普通字段不变。
- 脱敏：长 Key 保留前 4 位 + `****`；短 Key 返回 `****`；解密失败返回 `****`。
- 非法密钥长度抛异常。

### 11.2 `DataSourceRegistryTest`

- 连接器按 `getSourceName()` 建立索引。
- `getConnector("weibo")` 命中，未知 code 返回 empty。
- 启动补齐：已有 code 不插入；缺失 code 全部插入；插入字段与默认配置一致。
- 数据库异常不导致启动失败。

### 11.3 `HealthCheckerTest`

- 连续 3 次失败后 `status=error`，并写入 `last_health_check_at`。
- 第 3 次之前的 `status` 不变。
- 成功一次后计数清零、`status=healthy`。
- 禁用源跳过检查。
- 无连接器的启用源标记 `error`。
- 单个源抛异常不影响后续源。

### 11.4 `DataSourceManagementServiceTest`

- 用户 `custom_config` 覆盖全局 `config`。
- 用户 `enabled=false` 时有效配置为禁用。
- 无用户配置行时回退全局。
- 返回的 `config` 已脱敏，不含密文或明文 Key。
- 无连接器时禁止启用。

---

## 12. 兼容性与风险

| 风险 | 处理 |
|---|---|
| 现有 `/api/v1/datasource` 行为变化 | `collectForProject` 保留；v1 Controller 不改 |
| 历史 `trend_data` 无 `source_id` | 允许 NULL，统计忽略 |
| `source_id` 外键与批量 `INSERT IGNORE` | 新写入都带有效 `source_id`；历史数据不涉及 |
| 启动顺序：Registry 查表时表尚未建好 | `ApplicationRunner` 在 SQL init 之后执行；异常只记日志 |
| 加密密钥缺失 | prod 启动失败；dev 使用固定开发密钥并 WARN |
| 未实现连接器被启用 | 启用接口拒绝；健康检查兜底标记 error |
| 同一源重复触发 | 内存 `running` 标记 + `last_sync_at` 开始时更新 |
| WebSocket token 出现在 URL | 文档标注；后续可改首帧认证 |
| `sync_interval_hours` 被降频覆盖 | 不修改数据库值，有效间隔运行时计算，恢复后自动回到基础间隔 |
| MySQL JSON 列绑定 | 实体用 String，Service 用 ObjectMapper 解析，符合现有项目约定 |

---

## 13. 实现顺序（供后续计划使用）

1. 依赖与配置：`pom.xml` 加 WebSocket；`application.yml` 默认数据源；`.env.example` / compose。
2. 数据库：迁移脚本 + `init.sql` 同步更新。
3. 实体/Mapper：三个新实体、三个 Mapper、`TrendData` 扩展、`insertIgnoreBatch` 扩展。
4. 加密与注册中心：`ConfigCryptoService`、`DataSourceConfig`、`DataSourceRegistry` + 测试。
5. 健康检查：`HealthChecker` + 测试。
6. 同步日志：`SyncLogger` + 统计查询。
7. 采集改造：`DataSourceConnector` 重载、`CollectorService`、`CollectorScheduler`、`CollectorQueue`。
8. 管理服务与接口：`DataSourceManagementService`、`DataSourceV2Controller`、`ResultCode` 6xxx + 测试。
9. WebSocket：配置、握手拦截器、广播 Handler、`SecurityConfig` 放行。
10. 文档：在 `docs/03-api-design.md` 增加 `/api/v2/datasources` 说明，并修正文末已有的旧错误码示例（可选，随改动顺手做）。
11. 全量验证：`mvn test`、`mvn package`，并检查 `init.sql` 与迁移脚本在 MySQL 8 上可重复执行。
