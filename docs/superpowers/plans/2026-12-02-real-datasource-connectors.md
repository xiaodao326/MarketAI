# 真实数据源 Connector 与自定义上传实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把微博、知乎、App Store 升级为真实抓取连接器，新增 CSV/Excel/JSON 自定义上传，并用真实集成测试验证四个 Connector。

**Architecture:** 在现有 `ai/datasource` 模块上增加 `HttpUtils` / `SourceRateLimiter` / `RobotsTxtChecker` 基础设施；`DataSourceConnector` 增加项目级 `fetchForProject` 默认方法，App Store 覆盖为按竞品 app 抓取；`CollectorService` 改为按项目调用；自定义上传走独立 parser + service + controller，复用 `trend_data` 与 `INSERT IGNORE`。

**Tech Stack:** Spring Boot 3.2.3、Java 21、MyBatis-Plus 3.5.5、OkHttp 4.12、Apache POI 5.2.5、opencsv 5.9、JDK DOM、Jackson、Mockito/JUnit 5。

**Spec:** `docs/superpowers/specs/2026-12-02-real-datasource-connectors-design.md`

## Global Constraints

- Java 21；Spring Boot 3.2.3；不升级现有框架版本。
- 只新增依赖：`org.apache.poi:poi-ooxml:5.2.5`、`com.opencsv:opencsv:5.9`。
- `base_url` 统一是 **origin**（`scheme://host`），连接器追加固定路径。
- 微博/知乎每个项目只请求一次热榜；每个关键词始终输出 2 个点（未命中记 0）。
- App Store 每个竞品 app 输出 3 个点（无评论记 0）；全部 app 失败时抛异常。
- 每个逻辑 HTTP 请求前 `SourceRateLimiter.acquire`；`HttpUtils` 内部重试不重复占令牌；acquire 超时/中断抛 `DataSourceRateLimitException`。
- 进度：`total` = 本次可采集项目数，`processed` = 已完成项目数；跳过项目不计入。
- `HealthChecker` 使用全局有效配置调用 `healthCheck(config)`。
- 默认 `mvn test` 不联网；真实调用只在 `@Tag("integration")` + `integration` profile 中。
- 上传文件最大 10MB、最多 50,000 行；`value` 绝对值 < `10^13`，scale 2；`keyword` 1–100 字符。
- 不得提交 `application.yml` 的 DeepSeek Key 改动；实现前 controller 会 stash 该改动，完成后恢复。
- 不得提交 `1.md`、`docs/superpowers/` 之外的无关文件；不 push。
- 注释、文档中文；测试默认纯 Mockito/JUnit 5。

## Review Focus

- 非项目所有者上传 → 2002；项目不存在 → 2001；service 测试覆盖。
- 微博/知乎 403、robots 禁止、JSON 结构异常时不得伪装成成功；连接器测试覆盖。
- App Store 无评论输出 0 值 vs 所有 app 网络失败抛异常；测试覆盖。
- 限流 acquire 超时/中断抛异常，不能返回空；测试覆盖。
- 上传非法日期/数值/重复行时 `totalRows/importedRows/skippedRows/invalidRows` 统计正确；测试覆盖。
- `competitorApps` 非法 appId、空列表、重复 appId；项目服务测试覆盖。

---

## File Structure

```text
backend/pom.xml                                          修改：POI/opencsv/surefire profile
backend/src/main/resources/application.yml              修改：multipart + 数据源 config
backend/src/main/resources/db/migrations/
  2026-12-02-real-connectors.sql                         新增：competitor_apps + weibo base_url
backend/src/main/resources/db/init.sql                  修改：projects.competitor_apps
backend/src/main/resources/prompts/sentiment.txt         新增
backend/src/main/java/com/marketai/backend/
  entity/CompetitorApp.java                              新增
  entity/Project.java                                    修改
  handler/JsonCompetitorAppsTypeHandler.java             新增
  dto/project/CreateProjectRequest.java                  修改
  dto/project/UpdateProjectRequest.java                  修改
  vo/project/ProjectVO.java                              修改
  service/impl/ProjectServiceImpl.java                   修改
  service/CustomDataSourceService.java                   新增
  service/impl/CustomDataSourceServiceImpl.java          新增
  controller/CustomDataSourceController.java             新增
  dto/datasource/CustomUploadRequest.java                新增
  vo/datasource/CustomParseResultVO.java                 新增
  vo/datasource/CustomUploadResultVO.java                新增
  ai/datasource/DataSourceConnector.java                 修改：fetchForProject
  ai/datasource/CollectorService.java                    修改：按项目采集
  ai/datasource/health/HealthChecker.java               修改：配置感知健康检查
  ai/datasource/impl/WeiboHotConnector.java              重写：真实接口
  ai/datasource/impl/ZhihuTrendConnector.java            新增
  ai/datasource/impl/AppStoreReviewConnector.java        新增
  ai/datasource/impl/CustomUploadConnector.java          新增
  ai/datasource/util/HttpUtils.java                      新增
  ai/datasource/util/SourceRateLimiter.java              新增
  ai/datasource/util/RobotsTxtChecker.java               新增
  ai/datasource/util/DataSourceHttpException.java        新增
  ai/datasource/util/DataSourceRateLimitException.java   新增
  ai/datasource/util/SentimentAnalyzer.java              新增
  ai/datasource/dto/SentimentResult.java                 新增
  ai/datasource/custom/ParsedFile.java                   新增
  ai/datasource/custom/CustomFileParser.java             新增
  ai/datasource/custom/CsvFileParser.java                新增
  ai/datasource/custom/ExcelFileParser.java              新增
  ai/datasource/custom/JsonFileParser.java               新增
  mapper/TrendDataMapper.java                            修改：insertIgnoreBatch 返回 int
backend/src/test/java/com/marketai/backend/
  handler/JsonCompetitorAppsTypeHandlerTest.java         新增
  service/ProjectServiceTest.java                        修改
  ai/datasource/util/HttpUtilsTest.java                  新增
  ai/datasource/util/SourceRateLimiterTest.java          新增
  ai/datasource/util/RobotsTxtCheckerTest.java           新增
  ai/datasource/util/SentimentAnalyzerTest.java          新增
  ai/datasource/CollectorServiceTest.java                修改
  ai/datasource/health/HealthCheckerTest.java            修改
  ai/datasource/impl/WeiboHotConnectorTest.java          重写/扩展
  ai/datasource/impl/ZhihuTrendConnectorTest.java        新增
  ai/datasource/impl/AppStoreReviewConnectorTest.java    新增
  ai/datasource/custom/CustomFileParserTest.java         新增
  service/impl/CustomDataSourceServiceImplTest.java      新增
  integration/WeiboHotConnectorIntegrationTest.java      新增（@Tag integration）
  integration/ZhihuTrendConnectorIntegrationTest.java    新增（@Tag integration）
  integration/AppStoreReviewConnectorIntegrationTest.java 新增（@Tag integration）
  integration/CustomUploadIntegrationTest.java           新增（@Tag integration）
docs/03-api-design.md                                    修改：custom 上传接口
CLAUDE.md                                                修改：新 Connector 说明
```

---

### Task 1: 依赖、配置、迁移

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/src/main/resources/application.yml`
- Create: `backend/src/main/resources/db/migrations/2026-12-02-real-connectors.sql`
- Modify: `backend/src/main/resources/db/init.sql`

**Interfaces:**
- Produces: POI/opencsv 依赖；`spring.servlet.multipart.max-file-size=10MB`；`weibo`/`zhihu`/`app_store` 的 `user_agent`、`rate_limit_per_minute`、`page_limit`、`health_app_id` 配置键；`projects.competitor_apps` 列。

- [ ] **Step 1: 在 `pom.xml` 增加依赖**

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

- [ ] **Step 2: 在 `pom.xml` 增加 Surefire 默认排除与 integration profile**

默认 `<excludedGroups>integration</excludedGroups>`；profile `integration` 设置 `<groups>integration</groups>` 且清空 `excludedGroups`。保持 Spring Boot Maven 插件不变。

- [ ] **Step 3: 更新 `application.yml`**

- 增加：
  ```yaml
  spring:
    servlet:
      multipart:
        max-file-size: 10MB
        max-request-size: 12MB
  ```
- `weibo.config`：
  ```yaml
  base_url: https://weibo.com
  user_agent: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
  rate_limit_per_minute: 10
  respect_robots_txt: true
  ```
- `zhihu.config` 增加 `limit: 50`、`user_agent`、`rate_limit_per_minute: 20`、`respect_robots_txt: true`。
- `app_store.config` 增加 `page_limit: 3`、`max_reviews: 50`、`rate_limit_per_minute: 30`、`respect_robots_txt: true`、`health_app_id: 414478124`。
- 不要触碰 `marketai.ai.deepseek.api-key` 行。

- [ ] **Step 4: 写迁移脚本**

`2026-12-02-real-connectors.sql`：
- 复用 `add_column_if_not_exists` 过程，为 `projects` 添加：
  ```sql
  `competitor_apps` JSON NULL COMMENT '竞品 app 映射: [{"name":"微信","appId":"414478124"}]'
  ```
- 仅当 `weibo` 的 `config.base_url` 仍等于旧 GitHub 快照地址时，更新为 `https://weibo.com`：
  ```sql
  UPDATE data_sources
     SET config = JSON_SET(COALESCE(config, JSON_OBJECT()), '$.base_url', 'https://weibo.com')
   WHERE code = 'weibo'
     AND JSON_UNQUOTE(JSON_EXTRACT(config, '$.base_url'))
         = 'https://raw.githubusercontent.com/justjavac/weibo-trending-hot-search/master/raw/';
  ```
- 删除临时过程；脚本可重复执行。

- [ ] **Step 5: 更新 `init.sql`**

在 `projects` 的 `competitors` 后加入 `competitor_apps JSON NULL`。不改其他表。

- [ ] **Step 6: 验证**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: `BUILD SUCCESS`
若本机 MySQL 可用，执行迁移两次并确认列存在；否则记录未执行。

- [ ] **Step 7: Commit**

只 stage：`backend/pom.xml`、`backend/src/main/resources/application.yml`、迁移文件、`init.sql`。不得 stage `1.md` 或 `application.yml` 的 Key 改动（controller 已 stash）。

---

### Task 2: 项目级竞品 app 映射

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/entity/CompetitorApp.java`
- Create: `backend/src/main/java/com/marketai/backend/handler/JsonCompetitorAppsTypeHandler.java`
- Modify: `backend/src/main/java/com/marketai/backend/entity/Project.java`
- Modify: `backend/src/main/java/com/marketai/backend/dto/project/CreateProjectRequest.java`
- Modify: `backend/src/main/java/com/marketai/backend/dto/project/UpdateProjectRequest.java`
- Modify: `backend/src/main/java/com/marketai/backend/vo/project/ProjectVO.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/ProjectServiceImpl.java`
- Test: `backend/src/test/java/com/marketai/backend/handler/JsonCompetitorAppsTypeHandlerTest.java`
- Test: `backend/src/test/java/com/marketai/backend/service/ProjectServiceTest.java`

**Interfaces:**
- `CompetitorApp`：`String name; String appId;`，`@Data @NoArgsConstructor @AllArgsConstructor`。
- `JsonCompetitorAppsTypeHandler extends BaseTypeHandler<List<CompetitorApp>>`；空/非法 JSON 返回空列表。
- `Project.competitorApps`：`@TableField(typeHandler = JsonCompetitorAppsTypeHandler.class)`。
- `ProjectServiceImpl.validateCompetitorApps(List<CompetitorApp>)`：null → 空；最多 20；name 非空 ≤100；appId 匹配 `\d{6,12}`；按 appId 去重保留第一个；非法抛 `BusinessException(ResultCode.PARAM_ERROR.getCode(), "竞品 app 配置不合法")`。

- [ ] **Step 1: 写失败测试**

`JsonCompetitorAppsTypeHandlerTest`：
- 合法数组往返 `[{"name":"微信","appId":"414478124"}]`。
- null/空串返回空列表。
- 非法 JSON 返回空列表。

`ProjectServiceTest` 增补：
- 创建项目带 `competitorApps`，VO 包含映射。
- 更新项目只改 `competitorApps`。
- 非法 appId（非数字/长度不对）抛 `BusinessException` 且 code=400。
- 空列表合法。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=JsonCompetitorAppsTypeHandlerTest,ProjectServiceTest`
Expected: FAIL（类型/字段不存在）。

- [ ] **Step 3: 实现实体、TypeHandler、DTO/VO 与映射**

`ProjectServiceImpl.create` 与 `update` 调用校验；`toVO` 映射 `competitorApps`。`CreateProjectRequest`/`UpdateProjectRequest` 增加 `List<CompetitorApp> competitorApps`，加 Swagger 描述。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=JsonCompetitorAppsTypeHandlerTest,ProjectServiceTest`
Expected: PASS。

- [ ] **Step 5: Commit**

只 stage 上述文件。

---

### Task 3: HTTP、限流与 robots 基础设施

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/DataSourceHttpException.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/DataSourceRateLimitException.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/HttpUtils.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/SourceRateLimiter.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/RobotsTxtChecker.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/util/HttpUtilsTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/util/SourceRateLimiterTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/util/RobotsTxtCheckerTest.java`

**Interfaces:**
```java
public class HttpUtils {
    public HttpUtils(ObjectMapper objectMapper)
    public String get(String url, Map<String,String> headers)
    public JsonNode getJson(String url, Map<String,String> headers)
    public String getXml(String url, Map<String,String> headers)
}
public class SourceRateLimiter {
    public void acquire(String sourceCode, int permitsPerMinute)
}
public class RobotsTxtChecker {
    public boolean isAllowed(String url, String userAgent, boolean enabled)
}
```

- `HttpUtils`：OkHttpClient connect 10s/read 15s/write 15s；默认浏览器 UA；网络异常/5xx/429 重试 3 次，退避 1s/2s，429 读 `Retry-After`；其他 4xx 直接抛 `DataSourceHttpException`；不打印响应体。
- `SourceRateLimiter`：按 source code 令牌桶；`permits<=0` 不限流；最长等待 60s，超时/中断抛 `DataSourceRateLimitException`；包级构造 `SourceRateLimiter(LongSupplier nanoTime, long maxWaitNanos)` 供测试。
- `RobotsTxtChecker`：缓存 host→规则 1 小时；`enabled=false` 直接允许；robots 不可达默认允许并 WARN；`Allow/Disallow` 取最长匹配。

- [ ] **Step 1: 写失败测试**

`HttpUtilsTest`（MockWebServer）：
- 200 返回 body；请求带默认 UA。
- 第一次 500、第二次 200 → 最终成功，验证重试。
- 429 + `Retry-After: 1` → 重试后成功。
- 404 → 抛 `DataSourceHttpException`，不重试（验证 server 只收到 1 次）。

`SourceRateLimiterTest`（fake nanoTime）：
- `permits=60000`（1ms 间隔）连续两次，第二次推进时间 ≥ 1ms。
- `permits=0` 不等待。
- `maxWaitNanos=0` 时等待超时抛 `DataSourceRateLimitException`。

`RobotsTxtCheckerTest`：
- mock HttpUtils 返回 `User-agent: *\nDisallow: /private\nAllow: /private/public`；`/private/x` false，`/private/public/x` true。
- robots 请求失败 → true。
- `enabled=false` → true 且不调用 HttpUtils。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=HttpUtilsTest,SourceRateLimiterTest,RobotsTxtCheckerTest`
Expected: FAIL（类不存在）。

- [ ] **Step 3: 实现三个组件与两个异常**

- [ ] **Step 4: 运行测试确认通过**

Expected: PASS。

- [ ] **Step 5: Commit**

只 stage 上述 5 个生产文件与 3 个测试。

---

### Task 4: 情感分析

**Files:**
- Create: `backend/src/main/resources/prompts/sentiment.txt`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/dto/SentimentResult.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/util/SentimentAnalyzer.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/util/SentimentAnalyzerTest.java`

**Interfaces:**
```java
@Component
public class SentimentAnalyzer {
    public SentimentAnalyzer(LLMFactory llmFactory, ObjectMapper objectMapper)
    public BigDecimal analyze(List<String> reviews, double fallbackRating)
}
```
- 去重、去空、每条截断 500 字符、最多 50 条。
- Prompt 文件内容见设计 8 节。
- `LLMFactory.getProvider().chatStructured(ChatRequest.of(system, user), SentimentResult.class)`。
- 结果 clamp [0,1]，scale 2；异常/非法 JSON 回退 `BigDecimal.valueOf(fallbackRating / 5.0)`。
- 空评论直接回退。

- [ ] **Step 1: 写失败测试**

- 正常返回 `0.85`。
- LLM 抛异常 → 回退 `4.0/5.0 = 0.80`。
- 非法 JSON/解析异常 → 回退。
- 空评论 → 回退且不调用 LLM。
- 分数 1.5 → clamp 1.00；-1 → 0.00。

- [ ] **Step 2: 运行失败** `mvn test -Dtest=SentimentAnalyzerTest`。
- [ ] **Step 3: 实现 prompt、DTO、analyzer。**
- [ ] **Step 4: 运行通过。**
- [ ] **Step 5: Commit。**

---

### Task 5: 项目级采集接口、Collector 与 HealthChecker

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceConnector.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorService.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/health/HealthChecker.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorServiceTest.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/health/HealthCheckerTest.java`

**Interfaces:**
```java
default List<TrendDataPoint> fetchForProject(Project project, LocalDate start, LocalDate end,
                                             Map<String,Object> config) { ... }
```
- Collector：
  - 先构建可采集项目列表（resolve 成功、enabled、connector 非空）；`total = list.size()`。
  - 每个项目调用 `fetchForProject`，重试 2 次；成功返回点则该项目成功；抛异常则该项目失败。
  - 每个点填 `projectId`、`sourceId`、默认 `confidence=1.00`，入队。
  - 进度按项目推进，项目级消息给 owner，聚合消息通用计数；失败/成功计数、日志、健康反馈保持现有语义。
  - `collectFromSource` 单项目：total=1，按项目调用一次。
- HealthChecker：
  - 构造增加 `DataSourceManagementService managementService`。
  - `checkOne` 用 `managementService.resolve(code, null)` 取配置与连接器；`connector.healthCheck(resolved.getConfig())`。
  - 连接器缺失/robots/403/异常按现有 warning/error 规则。

- [ ] **Step 1: 更新/新增测试**

CollectorServiceTest：
- `fetchForProject` 被调用一次（不是每关键词一次），config 传给连接器。
- 部分项目失败 → `partial`；全部失败 → `failed`；跳过的项目不计入 total。
- 现有信号量泄漏回归仍通过。

HealthCheckerTest：
- mock `managementService.resolve("weibo", null)` 返回 config；verify `connector.healthCheck(config)` 被调用。
- resolve 为空/连接器缺失 → error。
- 现有 warning/error 三击测试仍通过。

- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现接口、Collector、HealthChecker。**
- [ ] **Step 4: 运行通过：** `mvn test -Dtest=CollectorServiceTest,HealthCheckerTest`。
- [ ] **Step 5: Commit。**

---

### Task 6: 微博真实连接器

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/WeiboHotConnector.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/impl/WeiboHotConnectorTest.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/integration/WeiboHotConnectorIntegrationTest.java`

**Interfaces:**
```java
@Component
public class WeiboHotConnector implements DataSourceConnector {
    public WeiboHotConnector(HttpUtils httpUtils,
                             SourceRateLimiter rateLimiter,
                             RobotsTxtChecker robotsTxtChecker)
    // getSourceName() = "weibo"
    // fetch(keyword, start, end, config) 用于单测/手动
    // fetchForProject(project, start, end, config) 每个项目请求一次
    // healthCheck() / healthCheck(config)
}
```
- URL：`base_url`（默认 `https://weibo.com`）+ `/ajax/side/hotSearch`。
- headers：`User-Agent`、`Referer: https://weibo.com/`、`Accept`。
- 解析 `data.realtime[]` 的 `word`、`num`、`rank`/`realpos`。
- 每个项目关键词输出两个点：`social_mentions=num`、`social_rank=rank`；未命中 0；`data_date=LocalDate.now()`；`raw_data` 命中条目。
- robots 禁止 → WARN + 空；网络/5xx/429 → 抛 `DataSourceHttpException`。
- `healthCheck(config)`：robots + acquire + GET；失败返回 false。

- [ ] **Step 1: 写失败单测**

mock `HttpUtils.getJson` 返回样例；断言命中/未命中、两个 metric、rank、raw_data；`fetchForProject` 只调用一次 `getJson`（即使项目有 3 个关键词）；robots 禁止返回空。

- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过。**
- [ ] **Step 5: 写集成测试**

`@Tag("integration")`；构造真实 `HttpUtils`/`SourceRateLimiter`/`RobotsTxtChecker`；Project 的 keywords 用 `["科技","AI"]`；调用 `fetchForProject` 与 `healthCheck(config)`；记录状态与结果。若 403/超时/robots 禁止，测试记录降级结果而不是断言成功。

- [ ] **Step 6: Commit。**

---

### Task 7: 知乎连接器

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/ZhihuTrendConnector.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/impl/ZhihuTrendConnectorTest.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/integration/ZhihuTrendConnectorIntegrationTest.java`

**Interfaces:**
```java
@Component
public class ZhihuTrendConnector implements DataSourceConnector {
    public ZhihuTrendConnector(HttpUtils httpUtils,
                               SourceRateLimiter rateLimiter,
                               RobotsTxtChecker robotsTxtChecker)
    // getSourceName() = "zhihu"
}
```
- URL：`base_url`（默认 `https://www.zhihu.com`）+ `/api/v3/feed/topstory/hot-lists/total?limit={limit}`。
- headers：UA、`Referer: https://www.zhihu.com/hot`、`Accept`。
- 解析 `data[]` 的 `target.title`/`target.excerpt`/`target.metrics.answer_count`/`target.metrics.follower_count`，字段缺失容错。
- 每个关键词两个点：`social_mentions` = 关注数之和（缺失用回答数），`social_rank` = 最佳排名；未命中 0；raw_data 最多 5 条。
- `fetchForProject` 每个项目只请求一次。
- 403 → WARN + 空；网络/5xx/429 → 抛异常。
- `healthCheck(config)` 真实轻量请求。

- [ ] **Step 1-4: 单测 TDD（样例 JSON、多命中、字段缺失、无命中、单次请求）。**
- [ ] **Step 5: 集成测试（`@Tag("integration")`，真实请求并记录降级）。**
- [ ] **Step 6: Commit。**

---

### Task 8: App Store 连接器

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/AppStoreReviewConnector.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/impl/AppStoreReviewConnectorTest.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/integration/AppStoreReviewConnectorIntegrationTest.java`

**Interfaces:**
```java
@Component
public class AppStoreReviewConnector implements DataSourceConnector {
    public AppStoreReviewConnector(HttpUtils httpUtils,
                                   SourceRateLimiter rateLimiter,
                                   RobotsTxtChecker robotsTxtChecker,
                                   SentimentAnalyzer sentimentAnalyzer)
    // getSourceName() = "app_store"
    // fetchForProject(Project, start, end, config) 读取 project.getCompetitorApps()
}
```
- RSS：`base_url`（默认 `https://itunes.apple.com`）+ `/cn/rss/customerreviews/page={page}/id={appId}/sortby=mostrecent/xml`。
- 每个 app 抓 `page=1..page_limit`，最多 `max_reviews` 条；DOM 解析 `entry` 的 `im:rating`/`title`/`content`/`updated`。
- 每个 app 输出 3 个点：`review_count`、`rating_avg`、`sentiment_score`；`keyword = competitorApp.name`；`data_date=LocalDate.now()`；`raw_data={appId,reviewCount,avgRating,sampleReviews}`。
- 无评论输出 0 值三点；单个 app 失败只记录；全部 app 失败抛最后一个异常。
- `healthCheck(config)` 用 `health_app_id`（默认 `414478124`）GET 第 1 页，失败返回 false。
- `fetch(keyword,...)` 返回空（项目级连接器，不在单元级调用）。

- [ ] **Step 1: 写失败单测**

mock `HttpUtils.getXml` 返回样例 XML；mock `SentimentAnalyzer` 返回 `0.75`；断言 3 个 metric、评论数、平均评分、raw_data；空 XML → 三个 0；一个 app 抛异常另一个成功 → 成功 app 有点；全部失败 → 抛异常。

- [ ] **Step 2-4: TDD。**
- [ ] **Step 5: 集成测试（真实 RSS，appId=414478124，name=微信；记录结果与 healthCheck）。**
- [ ] **Step 6: Commit。**

---

### Task 9: 上传解析器、Connector 与 Mapper 返回值

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/mapper/TrendDataMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/CustomUploadConnector.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/custom/ParsedFile.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/custom/CustomFileParser.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/custom/CsvFileParser.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/custom/ExcelFileParser.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/custom/JsonFileParser.java`
- Test: `backend/src/test/java/com/marketai/backend/ai/datasource/custom/CustomFileParserTest.java`

**Interfaces:**
```java
public interface CustomFileParser {
    boolean supports(String filename);
    ParsedFile parse(InputStream in, String filename);
}
public class ParsedFile {
    String fileType;
    List<String> columns;
    List<Map<String,String>> rows;
    int totalRows;
}
public class CustomUploadConnector implements DataSourceConnector {
    // getSourceName()="custom_upload"; fetchForProject 返回空; healthCheck=true
}
int insertIgnoreBatch(@Param("list") List<TrendData> list); // 返回受影响行数
```

- CSV：opencsv，UTF-8/BOM，第一行表头，最多 50,000 行。
- Excel：POI `WorkbookFactory`，第一个 sheet，`DataFormatter`，日期 `yyyy-MM-dd`，最多 50,000 行。
- JSON：Jackson，顶层数组或 `{"data":[...]}`，元素必须为对象，列取第一个对象键。
- 扩展名白名单：`.csv`、`.xlsx`、`.xls`、`.json`。

- [ ] **Step 1: 写失败测试**

- CSV 字符串 `keyword,value,date\nAI客服,120,2026-12-01` → 列/行/totalRows。
- POI 生成 `.xlsx` → 解析标题行与日期单元格。
- JSON 数组与 `{"data":[...]}`。
- 不支持扩展名抛 `IllegalArgumentException`。
- 超过 50,000 行抛异常（可用小上限的包级构造或直接构造 50,001 行，二选一并在计划中固定）。

- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现。**
- [ ] **Step 4: 运行通过。**
- [ ] **Step 5: Commit。**

---

### Task 10: 自定义上传 Service 与 Controller

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/datasource/CustomUploadRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/CustomParseResultVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/CustomUploadResultVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/CustomDataSourceService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/CustomDataSourceServiceImpl.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/CustomDataSourceController.java`
- Test: `backend/src/test/java/com/marketai/backend/service/impl/CustomDataSourceServiceImplTest.java`

**Interfaces:**
```java
public interface CustomDataSourceService {
    CustomParseResultVO parse(MultipartFile file);
    CustomUploadResultVO upload(Long userId, Long projectId, MultipartFile file, String columnMappingJson);
}
```
- `CustomUploadRequest`：`Long projectId; Map<String,String> columnMapping;`（内部解析用）。
- `CustomParseResultVO`：`String fileType; List<String> columns; List<Map<String,String>> preview; int totalRows;`
- `CustomUploadResultVO`：`int totalRows; int importedRows; int skippedRows; int invalidRows; List<RowError> errors;`
- Controller：`@RestController @RequestMapping("/api/v2/datasources/custom")`；
  - `POST /parse` consumes multipart，返回 `Result<CustomParseResultVO>`。
  - `POST /upload` consumes multipart，参数 `file`、`projectId`、`columnMapping`，返回 `Result<CustomUploadResultVO>`。
  - `@AuthenticationPrincipal User user`；service 内部校验项目归属。
- Service：
  - 解析 `columnMapping` JSON 为 `CustomUploadRequest`；必须含 keyword/value/date。
  - 项目归属：项目不存在 2001，非本人 2002。
  - `custom_upload` source id 从 `DataSourceMapper` 按 code 查询；不存在 6001。
  - 校验 keyword 1–100、value BigDecimal 且 |v| < 1e13、date 支持 4 种格式。
  - 构造 `TrendData`（source=`custom_upload`、metricType=`custom_metric`、confidence=1.00、rawData 原始行 JSON）。
  - 每 500 行 `insertIgnoreBatch`；`importedRows` 累加返回值；`skippedRows` 与 `invalidRows` 按设计 9.3；errors 最多 100 条。
  - 不要求 `custom_upload` 全局启用。

- [ ] **Step 1: 写失败测试**

- CSV 两行合法 → total=2, imported=2, skipped=0, invalid=0。
- 非法 value/date → invalid 计数、errors 行号。
- mock `insertIgnoreBatch` 返回 1（重复行）→ imported=1, skipped=1。
- 非项目所有者 → 2002；项目不存在 → 2001。
- columnMapping 缺字段 → 6003。
- `custom_upload` 源不存在 → 6001。

- [ ] **Step 2: 运行失败。**
- [ ] **Step 3: 实现 DTO/VO/Service/Controller。**
- [ ] **Step 4: 运行通过：** `mvn test -Dtest=CustomDataSourceServiceImplTest`。
- [ ] **Step 5: Commit。**

---

### Task 11: 自定义上传集成测试、文档与全量验证

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/integration/CustomUploadIntegrationTest.java`
- Modify: `docs/03-api-design.md`
- Modify: `CLAUDE.md`

**Steps:**

- [ ] **Step 1: 写 CustomUploadIntegrationTest**

`@Tag("integration")`；用真实 CSV/Excel/JSON 文件跑 `CustomFileParser`/service 的解析与映射（持久层 mock），断言列、行数、日期/数值映射。不依赖网络。

- [ ] **Step 2: 更新 `docs/03-api-design.md`**

增加：
- `POST /api/v2/datasources/custom/parse`
- `POST /api/v2/datasources/custom/upload`
- 请求/响应示例、10MB 限制、columnMapping 格式、错误码 6001/6003/2001/2002。

- [ ] **Step 3: 更新 `CLAUDE.md`**

在「多数据源管理（Phase 2）」后补一小段：真实 Connector 列表、`fetchForProject`、`HttpUtils`/限流/robots、上传解析器与依赖、集成测试 profile。

- [ ] **Step 4: 默认测试与打包**

Run:
```bash
cd backend && mvn test
cd backend && mvn package
```
Expected: 默认测试（不含 integration）全部通过，`BUILD SUCCESS`。

- [ ] **Step 5: 手动跑一次真实集成测试**

```bash
cd backend && mvn test -Pintegration -Dtest='*IntegrationTest'
```
记录 Weibo/知乎/App Store 的实际结果（成功/403/超时/robots 禁止）与 CustomUpload 结果；把真实调用结论写进报告，不伪造成功。

- [ ] **Step 6: 最终 `mvn test` 确认默认套件仍通过。**

- [ ] **Step 7: Commit**

只 stage：
- 集成测试文件；
- `docs/03-api-design.md`；
- `CLAUDE.md`；
- `docs/superpowers/specs/2026-12-02-real-datasource-connectors-design.md`；
- `docs/superpowers/plans/2026-12-02-real-datasource-connectors.md`。

不 stage `application.yml`、`1.md`。

---

## 实现注意事项

- 所有 Connector 的 `healthCheck()` 无参版本委托到 `healthCheck(Map.of())`，保持现有接口兼容。
- 所有 Connector 在真实请求前调用 `robotsTxtChecker.isAllowed(url, userAgent, respectRobots)`；false 时 WARN + 空。
- 所有 Connector 的 `fetchForProject` 只请求一次外部接口；关键词匹配在内存完成。
- `raw_data` 必须是合法 JSON；用 Jackson 序列化对象，不手工拼串。
- 真实接口返回结构可能与样例不同；解析器必须容错，字段缺失返回空/0，不抛 NPE。
- 单元测试不要联网；需要 HTTP 时用 MockWebServer 或 mock `HttpUtils`。
- 集成测试可以依赖网络，但只允许通过 `integration` profile 运行；结果如实报告。
- 不修改远端并行实现的代码；本计划只作用于本地 `main`。
