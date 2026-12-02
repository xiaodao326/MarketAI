# 真实数据源 Connector 与自定义上传设计（Phase 2.1）

- 日期：2026-12-02
- 状态：已实现（2026-12-02）
- 范围：微博、知乎、App Store 三个真实 Connector；自定义 CSV/Excel/JSON 上传；相关测试、配置、迁移
- 不在范围：前端页面、真实接口的登录/Cookie 托管、App Store 全量历史评论、微博/知乎日内排名历史

---

## 1. 背景与目标

Phase 2 已有多数据源管理骨架，但只有 `baidu_index`（Mock）和 `weibo`（GitHub 快照）两个连接器。本任务把数据源升级为真实抓取，并补一个用户自定义上传入口：

1. `WeiboHotConnector` 改为直接抓取微博热搜接口，输出 `social_mentions` 与 `social_rank`。
2. 新增 `ZhihuTrendConnector`，抓取知乎热榜并匹配关键词，输出关注数/回答数相关的 `social_mentions` 与 `social_rank`。
3. 新增 `AppStoreReviewConnector`，按项目配置的竞品 app ID 拉取 App Store 评论，输出 `review_count`、`rating_avg`、`sentiment_score`。
4. 新增 `CustomUploadConnector` 与自定义上传接口，支持 CSV/Excel/JSON，按用户列映射导入 `trend_data`。
5. 为四个 Connector 各写一个真实集成测试；单测覆盖解析、限流、重试、情感回退、列映射与校验。

---

## 2. 非目标

- 不做前端列映射配置页；`/parse` 与 `/upload` 先提供后端能力。
- 不处理微博/知乎的登录态、Cookie 池、验证码或签名逆向；只使用公开页面/公开接口 + 浏览器 UA。接口若要求登录态，连接器降级为返回空并记录原因。
- 不改变 `trend_data` 的日粒度设计；微博/知乎的排名是每日快照，不是日内变化。
- 不做 App Store 全量历史评论或分页游标持久化；只抓 RSS 最新页（可配置页数）。
- 不引入新的任务框架或爬虫框架；复用 `CollectorScheduler` / `CollectorService`。

---

## 3. 现状与约束

| 项 | 现状 | 本设计如何处理 |
|---|---|---|
| 竞品数据 | `projects.competitors` 是 `List<String>` 名称，没有 app ID | 新增 `projects.competitor_apps` JSON，存 `[{name, appId}]` |
| 连接器接口 | `fetch(keyword, start, end, config)` 按关键词调用 | 增加 `default fetchForProject(Project, start, end, config)`；默认循环关键词，App Store 覆盖 |
| 去重索引 | `uk_trend_data (project_id, keyword(50), source, metric_type, data_date)` | 保留五元组；自定义上传用 `metric_type=custom_metric` |
| 测试风格 | 纯 Mockito/JUnit 5，不联网、不启动 Spring | 单测继续 Mockito；真实调用放 `@Tag("integration")` + Maven profile |
| HTTP | 现有 Weibo 用 Hutool；项目已有 OkHttp | 统一用 OkHttp 封装 `HttpUtils` |
| 配置 | `marketai.datasource.sources[].config` 是 Map | 新增 `user_agent`、`rate_limit_per_minute`、`page_limit` 等键，沿用该 Map |
| 文档解析 | 无 POI/opencsv | 新增 POI 5.2.5、opencsv 5.9；App Store RSS 用 JDK DOM |
| 远端并行实现 | `origin/main` 有另一套多数据源实现 | 本任务在本地 `main` 继续；合并冲突留到网络恢复后处理 |

---

## 4. 关键决策（Approaches）

### 4.1 App Store 的“项目级抓取”

| 方案 | 做法 | 取舍 |
|---|---|---|
| **A（选中）** | `DataSourceConnector` 增加 `default fetchForProject(Project, start, end, config)`，默认循环项目关键词调用 `fetch`；App Store 覆盖为一次抓取所有 `competitorApps` | 无保留键、无重复关键词调用；接口向后兼容 |
| B | 给接口加 `isProjectScoped()`，采集器只调用一次 `fetch(null, ...)` | 需要约定 null keyword，语义不清晰 |
| C | 引入 `FetchContext` 参数对象，重构所有 Connector | 最干净，但改动面大，当前收益不足 |

选 A。

### 4.2 竞品 app ID 存储

| 方案 | 做法 | 取舍 |
|---|---|---|
| **A（选中，用户已确认）** | `projects.competitor_apps` JSON 列，`[{name, appId}]`；keyword 用 name | 数据模型清晰；需要迁移 + DTO/VO |
| B | 复用 `competitors` 字符串约定（`微信\|414478124`） | 不改表；格式脆弱，旧数据需手工调整 |
| C | 全局 YAML `name→appId` 映射 | 不改表；无法按项目区分 |

选 A。

### 4.3 去重键

- **A（选中）**：保留 `(project_id, keyword(50), source, metric_type, data_date)`。
- B：改成需求里的 `(project_id, keyword, source_id, data_date)`。会把同一天 App Store 的 `review_count`、`rating_avg`、`sentiment_score` 压成一条，不可取。

### 4.4 集成测试

- **A（选中）**：`@Tag("integration")` + Maven profile，默认 `mvn test` 排除，手动 `mvn test -Pintegration -Dtest='*IntegrationTest'` 跑一次真实调用。
- B：把真实调用放进默认测试套件。外部接口 403/超时会让本地和 CI 随机失败，违背项目现有纯 Mockito 约定。

### 4.5 情感分析

- **A（选中）**：每个 app 的评论批量（最多 50 条）调用一次 `LLMProvider.chatStructured`；失败或超时回退到评分映射。
- B：每条评论调一次 LLM。成本高、慢、易触发限流。
- C：纯本地词典。不满足“调用 LLM”的要求，只作为最后兜底。

### 4.6 Builder-check 决议

以下 8 个问题由设计者裁决，不再留给实现阶段猜：

1. **`base_url` 语义**：统一定义为 **origin**（`scheme://host`），连接器追加固定路径。例如 `https://weibo.com` + `/ajax/side/hotSearch`，`https://itunes.apple.com` + `/cn/rss/...`。新增迁移把旧种子行里的 GitHub/仅 host 地址修正为 origin；只更新仍等于旧种子值的行，不覆盖管理员自定义配置。
2. **无命中/无样本**：微博/知乎每个项目关键词**始终输出两个点**（`social_mentions`、`social_rank`），未命中记 `0`。App Store 每个竞品 app 始终输出三个点，无评论时三项均为 `0`。这样每日趋势连续，缺口语义明确。
3. **微博/知乎抓取次数**：覆盖 `fetchForProject`，**每个项目只请求一次热榜**，然后在一次响应里匹配所有项目关键词；`fetch(keyword, ...)` 保留给单测/手动调用。`rate_limit_per_minute` 不会被关键词数量放大。
4. **失败粒度**：连接器内部按关键词/app 捕获并记录；只要有一个单元成功，返回已成功的点（WARN 记录失败单元）；**所有单元都失败时抛异常**，由采集器重试/记失败/健康反馈。部分成功在同步日志中记为 `partial`，全部项目失败为 `failed`。
5. **限流与重试**：每个**逻辑 HTTP 请求**前 `acquire` 一次；`HttpUtils` 内部的重试不重复占令牌。`acquire` 超过 60s 或中断时抛 `DataSourceRateLimitException`，不返回空（避免把限流伪装成成功）。
6. **进度口径**：`total` = 本次实际可采集的项目数（已解析有效配置、连接器存在）；`processed` = 已完成项目数。跳过的项目不计入 `total`。不再按“关键词/数据点”混算。
7. **健康检查**：`HealthChecker` 改为通过 `DataSourceManagementService.resolve(code, null)` 取全局有效配置，调用 `healthCheck(config)`；微博/知乎/App Store 做轻量真实请求，robots 禁止/403/网络失败判为不健康。这样健康状态与 `test()` 语义一致。
8. **上传数值边界**：入库前校验 `BigDecimal` 可解析、绝对值 < `10^13`、scale 截断到 2 位；`keyword` 长度 ≤ 100。`invalidRows` 完整统计，`errors` 只截断展示前 100 条；`skippedRows = totalRows - importedRows - invalidRows`。

---

## 5. 数据模型

### 5.1 `projects.competitor_apps`

```sql
ALTER TABLE `projects`
    ADD COLUMN `competitor_apps` JSON NULL COMMENT '竞品 app 映射: [{"name":"微信","appId":"414478124"}]';
```

- 迁移文件：`backend/src/main/resources/db/migrations/2026-12-02-real-connectors.sql`，使用现有 `add_column_if_not_exists` 存储过程，幂等。
- `init.sql` 的 `projects` 建表同步加入该列（新库）。
- 实体：`Project.competitorApps`，`List<CompetitorApp>`，使用新的 `JsonCompetitorAppsTypeHandler`；`Project` 已是 `@TableName(autoResultMap = true)`。
- `CompetitorApp`：`String name; String appId;`。`appId` 只允许数字，长度 6–12；`name` 非空、长度 ≤ 100。创建/更新项目时校验，非法返回 `PARAM_ERROR`。
- `CreateProjectRequest` / `UpdateProjectRequest` / `ProjectVO` 增加 `competitorApps`；`ProjectServiceImpl` 映射。
- 最多 20 个竞品 app；为空时 App Store 连接器返回空，不报错。

### 5.2 `trend_data` 指标映射

| 数据源 | metricType | value 含义 | 说明 |
|---|---|---|---|
| weibo | `social_mentions` | 热搜热度值 `num` | 未上榜记 0 |
| weibo | `social_rank` | 热搜排名（1 起，越小越靠前） | 未上榜记 0 |
| zhihu | `social_mentions` | 匹配问题的关注数之和 | 无匹配记 0 |
| zhihu | `social_rank` | 最佳排名（1 起） | 无匹配记 0 |
| app_store | `review_count` | RSS 抓取到的评论条数 | 样本数，不是全量 |
| app_store | `rating_avg` | 评论平均星级 1–5 | 两位小数 |
| app_store | `sentiment_score` | 情感分 0–1 | 1 最正面 |
| custom_upload | `custom_metric` | 用户列映射的数值 | 统一指标类型 |

- `source` 字符串仍写连接器 `getSourceName()`；`source_id` 由采集器/上传服务填入。
- `confidence`：微博/知乎/App Store 为 `1.00`；自定义上传为 `1.00`；历史 Mock 数据保留原值。
- `raw_data`：微博/知乎保留命中的原始条目；App Store 保留 `{appId, reviewCount, avgRating, sampleReviews}`；自定义上传保留原始行 JSON。

---

## 6. 连接器设计

### 6.1 接口扩展

```java
public interface DataSourceConnector {
    String getSourceName();
    List<TrendDataPoint> fetch(String keyword, LocalDate start, LocalDate end);
    boolean healthCheck();

    default List<TrendDataPoint> fetch(String keyword, LocalDate start, LocalDate end,
                                       Map<String,Object> config) { ... }

    default boolean healthCheck(Map<String,Object> config) { ... }

    /**
     * 项目级采集入口。默认按项目关键词逐个调用 fetch(keyword, ...)。
     * 需要一次性读取项目级配置（如竞品 app 列表）的连接器覆盖此方法。
     */
    default List<TrendDataPoint> fetchForProject(Project project, LocalDate start, LocalDate end,
                                                 Map<String,Object> config) {
        List<TrendDataPoint> all = new ArrayList<>();
        if (project.getKeywords() == null) return all;
        for (String keyword : project.getKeywords()) {
            all.addAll(fetch(keyword, start, end, config));
        }
        return all;
    }

}
```

- 失败契约：连接器内部按关键词/app 捕获并记录；有任一单元成功即返回已成功的点；**所有单元都失败时抛异常**（`DataSourceHttpException` 或 `DataSourceRateLimitException`），由采集器统一重试/记失败/健康反馈。
- `WeiboHotConnector` / `ZhihuTrendConnector` 覆盖 `fetchForProject`：每个项目只请求一次热榜，再匹配所有关键词；`fetch(keyword, ...)` 保留给单测/手动调用。
- `AppStoreReviewConnector` 覆盖 `fetchForProject`，按 `competitorApps` 逐个 app 抓取。
- `CustomUploadConnector` 的 `fetchForProject` 返回空。
- `BaiduIndexConnector` 使用默认实现。

### 6.2 CollectorService 调整

- `collectSourceForAllProjects` 与 `collectFromSource` 从“逐关键词调用 `fetch`”改为“逐项目调用 `fetchForProject`”。
- 仍然逐项目 `resolve(code, project.getUserId())`，跳过禁用/无连接器。
- 对返回的每个点：
  - `projectId = project.id`；
  - `sourceId = source.id`（若连接器未设置）；
  - `confidence` 为空时默认 `1.00`；
  - 入队。
- 重试：整个 `fetchForProject` 调用失败时重试 2 次（共 3 次），退避 1s/2s；单项目失败不影响其他项目。
- 进度：先解析出本次实际可采集的项目列表，`total = 可采集项目数`，`processed = 已完成项目数`；跳过（禁用/无连接器）的项目不计入 `total`。进度消息遵守 I2 修复后的规则：项目级明细发给 owner，聚合消息只带通用计数。
- 同步日志与健康反馈逻辑不变；源级失败仍 `recordFailure`，项目级不污染全局健康。
- `HealthChecker` 同步调整：通过 `DataSourceManagementService.resolve(code, null)` 取全局有效配置，调用 `connector.healthCheck(config)`；真实连接器做轻量请求，robots/403/网络失败判为不健康。`HealthCheckerTest` 需要同步 mock `resolve`。

### 6.3 WeiboHotConnector（真实接口）

- URL：`https://weibo.com/ajax/side/hotSearch`
- 请求头：
  - `User-Agent`：配置 `user_agent`，缺省为 Chrome UA；
  - `Referer: https://weibo.com/`；
  - `Accept: application/json, text/plain, */*`。
- 响应：`data.realtime[]`，字段 `word`、`num`、`rank`/`realpos`。
- 匹配：项目关键词出现在 `word` 中；多个命中取 `num` 最大、排名最好的一条。
- 输出：每个关键词两个点：
  - `social_mentions = num`；
  - `social_rank = rank`（未上榜 0）；
  - `data_date = LocalDate.now()`；
  - `raw_data` = 命中条目 JSON。
- `fetchForProject`：每个项目请求一次热榜，然后对项目所有关键词做匹配；每个关键词始终输出两个点，未命中记 0。
- 限流：`rate_limit_per_minute` 默认 10；每个逻辑请求前 acquire。
- 合规：采集前 `RobotsTxtChecker` 检查 `/ajax/side/hotSearch`；被禁止则 WARN 并返回空。
- 失败：HTTP 网络异常/超时/5xx/429 抛 `DataSourceHttpException`（由采集器重试）；JSON 结构异常视为该次抓取失败；匹配为空是正常结果，返回两个 0 值点。
- 说明：`trend_data` 是日粒度，微博排名是每日首次采集的快照；日内多次采集会被唯一索引忽略。

### 6.4 ZhihuTrendConnector

- URL：`https://www.zhihu.com/api/v3/feed/topstory/hot-lists/total?limit={limit}`，`limit` 默认 50。
- 请求头：UA、`Referer: https://www.zhihu.com/hot`、`Accept: application/json`。
- 响应：`data[]`，条目的 `target.title` / `target.excerpt` / `target.metrics.answer_count` / `target.metrics.follower_count`；字段缺失时容错。
- 匹配：关键词出现在 `title` 或 `excerpt`；多个命中：
  - `social_mentions` = 匹配条目的关注数之和（缺失时用回答数）；
  - `social_rank` = 最佳排名（数组下标 + 1）；
  - `raw_data` = 命中条目数组（最多 5 条）。
  - 问题回答数写入 `raw_data`，不单独做指标（避免与关注数语义混淆）。
- `fetchForProject`：每个项目请求一次热榜，再匹配所有关键词；每个关键词始终输出两个点，未命中记 0。
- 限流：`rate_limit_per_minute` 默认 20；每个逻辑请求前 acquire。
- 合规/失败：同微博；接口可能要求签名/Cookie，若 403 则记录 WARN 并返回空；网络/5xx/429 抛异常由采集器重试。

### 6.5 AppStoreReviewConnector

- RSS：`https://itunes.apple.com/cn/rss/customerreviews/page={page}/id={appId}/sortby=mostrecent/xml`
- 每个 app 抓 `page=1..pageLimit`（默认 3），最多 `max_reviews`（默认 50）条评论。
- XML 解析：JDK DOM；条目 `entry` 的 `im:rating`、`title`、`content`、`updated`。
- 每个 app 输出三个点（`keyword = competitorApp.name`，`data_date = LocalDate.now()`）：
  - `review_count` = 实际解析到的评论数；
  - `rating_avg` = 平均星级（两位小数）；
  - `sentiment_score` = `SentimentAnalyzer.analyze(reviewContents, ratingAvg)`，0–1；
  - `raw_data` = `{appId, reviewCount, avgRating, sampleReviews:[前 5 条]}`。
- `fetchForProject`：读取 `project.getCompetitorApps()`；为空返回空；逐个 app 抓取，单个 app 失败只记录并继续；**全部 app 都失败时抛出最后一个异常**，触发采集器重试/失败。
- 无评论的 app 仍输出三个 0 值点，保证趋势连续；HTTP/网络失败不输出 0，而是计入失败。
- 限流：`rate_limit_per_minute` 默认 30；每页请求前 acquire。
- 合规：App Store RSS 为公开数据；仍经过 `RobotsTxtChecker`。
- 说明：RSS 只返回最近评论，`review_count` 是样本数；`rating_avg` 是样本平均分。

### 6.6 CustomUploadConnector

- `getSourceName() = "custom_upload"`；`fetchForProject` 返回空；`healthCheck` 返回 true。
- 它只用于让 `DataSourceRegistry` 认为 `custom_upload` 有连接器（便于“启用/禁用”校验），实际导入由 `CustomDataSourceService` 完成。
- 默认 `enabled=false`，不参与定时采集。

---

## 7. HTTP、限流与合规

### 7.1 `HttpUtils`

- `@Component`，内部持有共享 `OkHttpClient`：
  - connectTimeout 10s，readTimeout 15s，writeTimeout 15s；
  - 默认 UA：`Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ... Chrome/120 ... Safari/537.36`；
  - 每次请求可覆盖 headers。
- 方法：
  ```java
  String get(String url, Map<String,String> headers)
  JsonNode getJson(String url, Map<String,String> headers)
  String getXml(String url, Map<String,String> headers)
  ```
- 重试：网络异常 / 5xx / 429 重试 3 次，退避 1s、2s；429 优先读取 `Retry-After`；最终抛 `DataSourceHttpException`。
- 日志只记录 URL、状态码、耗时，不打印响应体。
- 4xx（非 429）不重试，直接抛异常或返回空（由连接器决定）。

### 7.2 `SourceRateLimiter`

- `@Component`，按 source code 维护令牌桶：`ConcurrentHashMap<String, Bucket>`。
- `acquire(String sourceCode, int permitsPerMinute)`：
  - `permitsPerMinute <= 0` 表示不限流；
  - 阻塞直到有令牌，最长等待 60s；
  - 超时或中断时抛 `DataSourceRateLimitException`（中断时恢复中断标志），不返回空、不伪装成功；
  - 使用 `System.nanoTime()`，测试可通过包级构造注入 `LongSupplier`。
- 每个**逻辑 HTTP 请求**前 acquire 一次；`HttpUtils` 内部的重试属于同一次逻辑请求，不重复占令牌。
- 默认值：weibo 10、zhihu 20、app_store 30；从 source config 的 `rate_limit_per_minute` 读取。

### 7.3 `RobotsTxtChecker`

- `@Component`，缓存 host → 规则（1 小时）。
- `isAllowed(String url, String userAgent)`：
  - 取 `scheme://host/robots.txt`；失败时默认允许并 WARN（不因 robots 不可达阻断采集）；
  - 解析 `User-agent: *` 段的 `Allow`/`Disallow`，取最长匹配路径；
  - 没有匹配规则时允许。
- 配置 `respect_robots_txt` 默认 true；连接器在请求前检查，被禁止则 WARN + 返回空。
- 注意：如果微博/知乎的 robots.txt 禁止其 AJAX 接口，连接器会返回空；这是合规要求。需要真实调用时可在配置里显式关闭并自行承担合规责任。

---

## 8. 情感分析 `SentimentAnalyzer`

- `@Component`，注入 `LLMFactory`、`ObjectMapper`。
- 方法：
  ```java
  BigDecimal analyze(List<String> reviews, double fallbackRating)
  ```
- 批处理：去重、过滤空串、每条截断 500 字符、最多 50 条；一次 `chatStructured` 调用。
- Prompt：`src/main/resources/prompts/sentiment.txt`
  ```
  你是市场研究助手。请对以下 App Store 评论做整体情感分析。
  评论：
  {{reviews}}

  只返回 JSON：{"score": 0.0-1.0, "label": "positive|neutral|negative", "reason": "..."}
  ```
- 结果 DTO `SentimentResult { BigDecimal score; String label; String reason; }`；分数 clamp 到 [0,1]，保留两位小数。
- LLM 失败、超时、返回非法 JSON 时：回退 `fallbackRating / 5.0`（clamp 0–1），记录 WARN。
- 评论为空时直接回退。
- 不在后台调用中接入每用户限流（这是系统级采集任务）；每个 app 最多一次 LLM 调用。

---

## 9. 自定义上传

### 9.1 接口

`CustomDataSourceController`，基础路径 `/api/v2/datasources/custom`：

#### `POST /parse`

- `multipart/form-data`：`file`
- 返回：
  ```json
  {
    "fileType": "csv|xlsx|xls|json",
    "columns": ["keyword","value","date"],
    "preview": [{"keyword":"AI客服","value":"120","date":"2026-12-01"}],
    "totalRows": 100
  }
  ```
- 只解析前 10 行做预览；不写库。

#### `POST /upload`

- `multipart/form-data`：
  - `file`
  - `projectId`（必填）
  - `columnMapping`（JSON 字符串）：`{"keyword":"列名","value":"列名","date":"列名"}`
- 返回：
  ```json
  {
    "totalRows": 100,
    "importedRows": 95,
    "skippedRows": 3,
    "invalidRows": 2,
    "errors": [{"row": 12, "message": "value 不是数字"}]
  }
  ```
- 权限：登录用户，且必须是 `projectId` 的所有者。

### 9.2 解析规则

| 格式 | 库 | 规则 |
|---|---|---|
| CSV | opencsv 5.9 | UTF-8，自动去 BOM；第一行表头；逗号分隔；最多 50,000 行 |
| Excel | Apache POI 5.2.5 | `WorkbookFactory` 读 `.xls/.xlsx`；第一个 sheet；第一行表头；`DataFormatter`；日期格式化为 `yyyy-MM-dd`；最多 50,000 行 |
| JSON | Jackson | 顶层数组，或 `{"data":[...]}`；元素必须是对象；列取第一个对象的键；最多 50,000 行 |

- 文件大小：`spring.servlet.multipart.max-file-size: 10MB`，`max-request-size: 12MB`；代码再校验一次。
- 扩展名/内容类型白名单：`.csv`、`.xlsx`、`.xls`、`.json`；其他返回 6003。
- 全部在内存解析，不落临时文件；不执行宏。
- 错误行不阻断整批：记录 `row`（1 起，表头不算）和原因，最多保留 100 条错误。

### 9.3 校验与入库

- `columnMapping` 必须包含 `keyword`、`value`、`date`；列名必须在表头中存在。
- `keyword`：非空，trim 后长度 1–100；否则跳过并记错误。
- `value`：`BigDecimal` 可解析、绝对值 < `10^13`（适配 `DECIMAL(15,2)`）、保留两位小数；否则跳过并记错误。
- `date`：支持 `yyyy-MM-dd`、`yyyy/MM/dd`、`yyyy/M/d`、`yyyy-MM-dd HH:mm:ss`；取日期部分；解析失败跳过。
- `invalidRows` 完整统计所有被跳过的非法行；`errors` 只保留前 100 条用于展示。
- 构造 `TrendData`：
  - `projectId`；
  - `keyword`；
  - `source = "custom_upload"`；
  - `sourceId = custom_upload 数据源 id`（从 `data_sources` 按 code 查询；不存在返回 6001）；
  - `metricType = "custom_metric"`；
  - `value`；
  - `dataDate`；
  - `rawData` = 原始行 JSON；
  - `confidence = 1.00`；
  - `createdAt = now`。
- 批量写入：每 500 行调用一次 `TrendDataMapper.insertIgnoreBatch`；把返回类型从 `void` 改为 `int`，`importedRows` 为受影响行数，`skippedRows = totalRows - importedRows - invalidRows`。
- 唯一索引仍为 `uk_trend_data` 五元组；重复行由 `INSERT IGNORE` 跳过。
- 不要求 `custom_upload` 全局启用；上传是用户主动操作。

### 9.4 安全

- 文件大小、行数、列数限制；文件名不落盘，不拼接路径。
- POI/opencsv 只在内存处理；不解析公式、不执行宏。
- JSON 只接受对象数组；拒绝任意嵌套对象作为行值（Value 转字符串后校验）。
- 上传接口不返回文件内容，只返回统计和错误。

---

## 10. 配置与依赖

### 10.1 Maven 依赖

```xml
<dependency>
    <groupId>org.apache.poi</groupId>
    <artifactId>poi-ooxml</artifactId>
    <version>5.2.5</version>
</dependency>
<dependency>
    <groupId>com.opencsv</groupId>
    <artifactId>opencsv</artifactId>
    <version>5.9</version>
</dependency>
```

- `poi-ooxml` 同时包含 `poi`，可读 `.xls` 与 `.xlsx`。
- App Store RSS 用 JDK DOM，不新增 XML 依赖。
- HTTP 复用现有 OkHttp 4.12.0。

### 10.2 `application.yml`

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 10MB
      max-request-size: 12MB

marketai:
  datasource:
    sources:
      - code: weibo
        # ...
        config:
          base_url: https://weibo.com
          user_agent: "Mozilla/5.0 ... Chrome/120 ..."
          rate_limit_per_minute: 10
          respect_robots_txt: true
      - code: zhihu
        enabled: false
        sync-interval-hours: 6
        config:
          base_url: https://www.zhihu.com
          limit: 50
          user_agent: "Mozilla/5.0 ... Chrome/120 ..."
          rate_limit_per_minute: 20
          respect_robots_txt: true
      - code: app_store
        enabled: false
        sync-interval-hours: 12
        config:
          base_url: https://itunes.apple.com
          page_limit: 3
          max_reviews: 50
          rate_limit_per_minute: 30
          respect_robots_txt: true
      - code: custom_upload
        enabled: false
        sync-interval-hours: 24
        config: {}
```

- `base_url` 统一是 **origin**，连接器追加固定路径。
- 已存在的 `data_sources` 行不会被 Registry 覆盖。迁移 `2026-12-02-real-connectors.sql` 会把仍等于旧种子值的 `weibo` / `zhihu` / `app_store` base_url 修正为 origin；管理员自定义过的行不动。连接器对缺失的 config 键使用默认值。
- 新库由 Registry 按 YAML 种子；已有库可通过 `PUT /api/v2/datasources/{code}/config` 更新。

---

## 11. 测试计划

### 11.1 单元测试（默认 `mvn test`）

- `HttpUtilsTest`：MockWebServer 验证 UA、超时、500/429 重试、成功解析；不打印响应体。
- `SourceRateLimiterTest`：注入可控 `LongSupplier`，验证 10/min 的令牌间隔、0 表示不限流、中断恢复。
- `RobotsTxtCheckerTest`：`Disallow`/`Allow` 最长匹配、robots 不可达默认允许、缓存。
- `WeiboHotConnectorTest`：样例 JSON，命中/未命中、热度与排名、raw_data。
- `ZhihuTrendConnectorTest`：样例 JSON，多命中聚合、字段缺失容错、无匹配。
- `AppStoreReviewConnectorTest`：样例 XML，分页、评分平均、评论数、情感分析 mock、单 app 失败隔离。
- `SentimentAnalyzerTest`：mock `LLMFactory`/`LLMProvider`，合法 JSON、非法 JSON 回退、空评论回退、分数 clamp。
- `CustomDataSourceServiceImplTest`：CSV/Excel（POI 生成）/JSON 解析、列映射、日期/数字校验、去重（mock mapper）、错误行不阻断。
- `JsonCompetitorAppsTypeHandlerTest`：空值、合法数组、非法 JSON 回退空列表、往返。
- `ProjectServiceTest` 增补：`competitorApps` 创建/更新/查询映射、非法 appId 校验。
- `HealthCheckerTest` 更新：mock `DataSourceManagementService.resolve(code, null)`，验证健康检查使用 `healthCheck(config)`；连接器不存在/robots/403/网络失败判为不健康。

### 11.2 真实集成测试（`@Tag("integration")`）

- `WeiboHotConnectorIntegrationTest`：真实 GET `weibo.com/ajax/side/hotSearch`，用关键词 `科技` 或 `AI`；记录状态、命中数、排名；同时验证 `healthCheck(config)`。若 403/超时/robots 禁止，记录降级结果（返回空/异常），并在报告中如实说明。
- `ZhihuTrendConnectorIntegrationTest`：真实 GET 知乎热榜；同样记录状态、降级和 `healthCheck(config)`。
- `AppStoreReviewConnectorIntegrationTest`：用公开 app（如微信 `414478124`）抓 RSS；断言能解析出评论或记录空结果；验证 `review_count`、`rating_avg`、`sentiment_score`（LLM 可用时）或回退分。
- `CustomUploadIntegrationTest`：真实 CSV/Excel/JSON 文件解析 + 列映射 + 入库逻辑（持久层 mock），不依赖外部网络。

### 11.3 Maven profile

- `src/test/java/.../integration/` 下的类标注 `@Tag("integration")`。
- `maven-surefire-plugin` 默认 `<excludedGroups>integration</excludedGroups>`。
- 新增 `integration` profile：`<groups>integration</groups>`，命令：
  ```bash
  cd backend && mvn test -Pintegration -Dtest='*IntegrationTest'
  ```
- 真实调用只跑一次并记录结果；默认 `mvn test` 保持 122+ 个确定性测试。

---

## 12. 风险与降级

| 风险 | 处理 |
|---|---|
| 微博/知乎接口要求 Cookie/签名，返回 403 | 浏览器 UA + Referer + 限流；403 时 WARN + 返回空；集成测试如实记录，不伪造成功 |
| robots.txt 禁止 AJAX 路径 | 默认遵守；被禁止则返回空；配置可显式关闭并记录 WARN |
| App Store RSS 只返回最近评论 | `review_count` 是样本数；在文档和 raw_data 中标注 |
| `trend_data` 日粒度，排名无日内历史 | 每日快照；唯一索引保留当天首次采集 |
| LLM 情感分析成本/延迟/限流 | 每 app 最多一次批量调用；失败回退评分映射；不阻塞采集 |
| POI 解析大文件/恶意文件 | 10MB + 50k 行 + 内存解析；不执行宏；异常行跳过 |
| 自定义上传并发重复 | `INSERT IGNORE` + 五元组唯一索引；`insertIgnoreBatch` 返回受影响行数 |
| `projects.competitor_apps` 前端未接入 | 先提供 DTO/VO/API；前端后续补 |
| 远端并行实现冲突 | 本任务在本地 main；合并时单独处理 |
| 真实接口变更 | 解析器容错；集成测试暴露；失败降级为空 |
| 健康检查真实请求可能因 robots/403 判为不健康 | 这是准确状态；管理员可在数据源配置中查看原因；不伪造健康 |
| base_url 迁移误改自定义配置 | 迁移只匹配旧种子值；其他值不动；连接器对缺失键用默认值 |

---

## 13. 实现顺序

1. 依赖与配置：POI、opencsv、multipart；`application.yml` 新增 source config。
2. 数据模型：`competitor_apps` 迁移 + base_url 修正 + `init.sql` + TypeHandler + DTO/VO + ProjectService 映射 + 测试。
3. HTTP 基础设施：`HttpUtils`、`SourceRateLimiter`、`RobotsTxtChecker`、`DataSourceHttpException`、`DataSourceRateLimitException` + 测试。
4. 情感分析：`sentiment.txt`、`SentimentResult`、`SentimentAnalyzer` + 测试。
5. 接口扩展与采集器：`fetchForProject`；`CollectorService` 按项目调用；`HealthChecker` 改用 `resolve + healthCheck(config)`；保持重试/日志/健康/进度。
6. Weibo 真实连接器 + 单测 + 集成测试。
7. 知乎连接器 + 单测 + 集成测试。
8. App Store 连接器 + 单测 + 集成测试。
9. 自定义上传：`CustomUploadConnector`、`CustomDataSourceService`、`CustomDataSourceController`、解析器 + 单测 + 集成测试。
10. 文档与全量验证：`docs/03-api-design.md` 补 `/custom/parse|upload`；`mvn test`、`mvn package`；手动跑一次 integration profile 并记录结果。

---

## 14. 兼容性

- `DataSourceConnector` 的新方法都是 `default`，现有 `BaiduIndexConnector`、`WeiboHotConnector` 不改也能编译；Weibo 会覆盖真实实现。
- `TrendDataMapper.insertIgnoreBatch` 从 `void` 改为 `int`：现有 `CollectorQueue` 忽略返回值，不影响；自定义上传使用返回值统计。
- `Project` 新增 `competitorApps` 字段；旧行该列为 NULL，TypeHandler 返回空列表；旧 API 不传该字段时保持空。
- `trend_data` 唯一索引不变；只新增列/表，不破坏历史数据。
- `application.yml` 新增 multipart 配置；默认 10MB，不影响现有请求。
- 远端并行实现的冲突不在本设计内解决；合并时以本设计的功能点为准逐项对齐。
