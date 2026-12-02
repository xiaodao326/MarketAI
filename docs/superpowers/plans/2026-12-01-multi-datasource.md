# 多数据源管理体系（Phase 2）实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 Phase 1 的两个数据源、全局 6 小时采集，扩展为可配置、可观测、可隔离的 `/api/v2/datasources` 多数据源管理体系。

**Architecture:** 数据库保存全局与用户级配置；`DataSourceRegistry` 索引连接器并补齐默认行；60 秒 tick 按源到期时间触发采集；健康检查维护连续失败计数并计算降频档位；`SyncLogger` 记录每次同步；`ConfigCryptoService` 负责 AES-256-GCM 加密与脱敏；原生 WebSocket 广播进度。

**Tech Stack:** Spring Boot 3.2.3、Java 21、MyBatis-Plus 3.5.5、MySQL 8、Redis、Spring WebSocket、Mockito、JUnit 5、AssertJ。

**Spec:** `docs/superpowers/specs/2026-12-01-multi-datasource-design.md`

## Global Constraints

- 后端实际使用 **Java 21**，不要改成 17。
- 本计划只新增 `spring-boot-starter-websocket`，不引入 POI、iText、XSLF、XXL-JOB、Jsoup。
- 新接口统一在 `/api/v2/datasources` 下；成功响应 `Result<T>` 的 `code=0`。
- 业务错误一律加到 `ResultCode`，通过 `BusinessException` 抛出。
- 新表不加 `deleted` 列，不使用逻辑删除；时间戳用数据库默认值。
- 敏感配置密文格式固定为 `enc:v1:` + Base64(IV ‖ ciphertext)，AES/GCM/NoPadding，12 字节 IV，128 位 tag。
- 不得把任何真实 API Key 写入 `application.yml`、文档或提交信息。
- 注释、文档使用简体中文。
- 单元测试只用 Mockito + JUnit 5，不启动 Spring 上下文，不依赖 MySQL/Redis。
- `trend_data.project_id` 是 NOT NULL，采集方法必须带项目上下文。
- 除非用户明确要求，否则不执行 `git commit`；本计划中的验证步骤不包含提交。

## Review Focus

- 用户级 `enabled=false` 与全局 `enabled=true` 并存时，项目采集必须跳过该源（Task 10 测试）。
- 连续失败 1 次、2 次、3 次必须分别为 `warning`、`warning`、`error`，成功一次恢复 `healthy`（Task 6 测试）。
- 嵌套配置中的 `api_key/secret/token/password`、空字符串、解密失败三种脱敏路径（Task 4 测试）。
- 启用无连接器的数据源必须被 API 拒绝；采集时连接器缺失必须写失败日志而不是抛异常（Task 8、Task 10 测试）。
- WebSocket 无 token 或 Redis token 不一致时必须拒绝握手（Task 12 测试）。
- 队列写入必须包含 `source_id/raw_data/confidence`，且 `raw_data`、`confidence` 为 null 时不报错（Task 9 测试）。

---

## File Structure

```text
backend/pom.xml                                          修改：WebSocket 依赖
backend/src/main/resources/application.yml              修改：数据源默认配置
backend/src/main/resources/db/init.sql                  修改：新表 + trend_data 列
backend/src/main/resources/db/migrations/
  2026-12-01-multi-datasource.sql                        新增：增量迁移
backend/src/main/java/com/marketai/backend/
  common/ResultCode.java                                修改：6xxx 错误码
  config/SecurityConfig.java                            修改：放行 /ws/**
  entity/DataSourceInfo.java                            新增
  entity/DataSourceUserConfig.java                      新增
  entity/DataSyncLog.java                               新增
  entity/TrendData.java                                 修改：sourceId/rawData/confidence
  mapper/DataSourceMapper.java                          新增
  mapper/DataSourceUserConfigMapper.java                新增
  mapper/DataSyncLogMapper.java                         新增
  mapper/TrendDataMapper.java                           修改：selectAvgConfidence
  ai/datasource/DataSourceConnector.java                修改：config 重载
  ai/datasource/CollectorQueue.java                     修改：新字段
  ai/datasource/CollectorService.java                   重写：按源/项目采集
  ai/datasource/CollectorScheduler.java                 重写：60 秒 tick
  ai/datasource/SyncLogger.java                         新增
  ai/datasource/DataSourceManagementService.java        新增
  ai/datasource/dto/TrendDataPoint.java                 修改：sourceId/rawData/confidence
  ai/datasource/dto/ResolvedSource.java                 新增
  ai/datasource/dto/SyncProgressMessage.java            新增（Task 9）
  ai/datasource/ws/SyncProgressWebSocketHandler.java    新增（Task 9）
  ai/datasource/registry/DataSourceConfig.java          新增
  ai/datasource/registry/DataSourceRegistry.java        新增
  ai/datasource/health/HealthChecker.java               新增
  ai/datasource/crypto/ConfigCryptoService.java         新增
  ai/datasource/ws/WebSocketConfig.java                 新增（Task 12）
  ai/datasource/ws/WebSocketAuthInterceptor.java        新增（Task 12）
  dto/datasource/UpdateDataSourceConfigRequest.java     新增（Task 8）
  dto/datasource/UpdateUserDataSourceRequest.java        新增（Task 8）
  dto/datasource/ToggleDataSourceRequest.java           新增（Task 8）
  vo/datasource/DataSourceVO.java                       新增
  vo/datasource/UserDataSourceVO.java                   新增
  vo/datasource/SyncLogVO.java                          新增
  vo/datasource/DataSourceStatsVO.java                  新增
  vo/datasource/DataSourceTestResultVO.java             新增
  controller/DataSourceV2Controller.java                新增
  ai/datasource/impl/WeiboHotConnector.java             修改：config 生效
  ai/datasource/impl/BaiduIndexConnector.java           修改：confidence
backend/src/main/resources/mapper/TrendDataMapper.xml   修改：新列 + 平均可信度
backend/src/test/java/com/marketai/backend/ai/datasource/
  crypto/ConfigCryptoServiceTest.java                   新增
  registry/DataSourceRegistryTest.java                  新增
  health/HealthCheckerTest.java                         新增
  SyncLoggerTest.java                                   新增
  DataSourceManagementServiceTest.java                  新增
  CollectorQueueTest.java                               新增
  CollectorServiceTest.java                             新增
  CollectorSchedulerTest.java                           新增
  ws/WebSocketAuthInterceptorTest.java                  新增
docker/.env.example                                     修改：加密密钥与数据源 Key
docker/docker-compose.yml                               修改：backend 环境变量
docs/03-api-design.md                                   修改：v2 接口说明
```

---

### Task 1: 依赖、默认配置与环境变量

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `docker/.env.example`
- Modify: `docker/docker-compose.yml`

**Interfaces:**
- Produces: 配置前缀 `marketai.datasource`，字段 `healthCheckIntervalMs`、`syncSemaphorePermits`、`encryptionKey`、`sources[]`，供 Task 4、5、10、11 使用。

- [ ] **Step 1: 在 `pom.xml` 的 `spring-boot-starter-web` 后加入 WebSocket 依赖**

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-websocket</artifactId>
</dependency>
```

- [ ] **Step 2: 替换 `application.yml` 中的 `marketai.datasource` 段**

删除 `collect-interval-hours`，写入：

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

- [ ] **Step 3: 在 `docker/.env.example` 末尾增加**

```bash
# ── 数据源配置加密密钥 (Base64 编码的 32 字节) ──
# 生成: openssl rand -base64 32
DATASOURCE_ENCRYPTION_KEY=

# 可选: 各数据源 API Key
GOOGLE_TRENDS_API_KEY=
TWITTER_API_KEY=
G2_API_KEY=
```

- [ ] **Step 4: 在 `docker/docker-compose.yml` 的 `backend.environment` 增加**

```yaml
      DATASOURCE_ENCRYPTION_KEY: ${DATASOURCE_ENCRYPTION_KEY}
      GOOGLE_TRENDS_API_KEY: ${GOOGLE_TRENDS_API_KEY:-}
      TWITTER_API_KEY: ${TWITTER_API_KEY:-}
      G2_API_KEY: ${G2_API_KEY:-}
```

- [ ] **Step 5: 验证依赖可解析**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: `BUILD SUCCESS`

---

### Task 2: 数据库迁移与 `init.sql`

**Files:**
- Create: `backend/src/main/resources/db/migrations/2026-12-01-multi-datasource.sql`
- Modify: `backend/src/main/resources/db/init.sql`

**Interfaces:**
- Produces: `data_sources`、`data_source_user_config`、`data_sync_logs` 三张表；`trend_data.source_id/raw_data/confidence` 三列与外键。

- [ ] **Step 1: 按设计文档 5.1/5.2 写迁移脚本**

脚本必须包含：

1. `CREATE TABLE IF NOT EXISTS data_sources`，字段与索引严格按设计文档 5.1。
2. `CREATE TABLE IF NOT EXISTS data_source_user_config`，包含 `UNIQUE KEY uk_user_source (user_id, source_id)`。
3. `CREATE TABLE IF NOT EXISTS data_sync_logs`，包含 `KEY idx_dsl_source_started (source_id, started_at)`。
4. 复用 `2026-05-13-competitor-analysis.sql` 的 `add_column_if_not_exists` 过程，为 `trend_data` 添加：
   - `source_id BIGINT NULL COMMENT '数据源 ID'`
   - `raw_data JSON NULL COMMENT '原始数据备份'`
   - `confidence DECIMAL(3,2) NULL COMMENT '数据可信度 0-1'`
5. 新增 `add_fk_if_not_exists` 过程：查 `INFORMATION_SCHEMA.TABLE_CONSTRAINTS`，存在则跳过；否则执行：
   ```sql
   ALTER TABLE `trend_data`
     ADD CONSTRAINT `fk_trend_data_source_id`
     FOREIGN KEY (`source_id`) REFERENCES `data_sources`(`id`) ON DELETE SET NULL;
   ```
6. 删除两个临时存储过程。

- [ ] **Step 2: 更新 `init.sql`**

- 在 `trend_data` 建表前插入 `data_sources` 建表语句。
- 修改 `trend_data` 的 `CREATE TABLE`，加入 `source_id`、`raw_data`、`confidence` 三列及外键。
- 在 `trend_data` 后插入 `data_source_user_config`、`data_sync_logs` 建表语句。
- 不要改动现有表结构和其他索引。

- [ ] **Step 3: 在 MySQL 8 上验证可重复执行（有 Docker 时）**

Run:
```bash
docker compose -f docker/docker-compose.dev.yml up -d mysql
mysql -h127.0.0.1 -uroot -proot123 marketai < backend/src/main/resources/db/migrations/2026-12-01-multi-datasource.sql
mysql -h127.0.0.1 -uroot -proot123 marketai < backend/src/main/resources/db/migrations/2026-12-01-multi-datasource.sql
mysql -h127.0.0.1 -uroot -proot123 marketai -e "SHOW COLUMNS FROM trend_data LIKE 'source_id';"
```
Expected: 两次执行均无错误；输出包含 `source_id`。
若本机没有 Docker/MySQL，记录「未执行数据库验证」，继续后续任务。

---

### Task 3: 实体与 Mapper

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/entity/DataSourceInfo.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/DataSourceUserConfig.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/DataSyncLog.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/DataSourceMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/DataSourceUserConfigMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/DataSyncLogMapper.java`
- Modify: `backend/src/main/java/com/marketai/backend/entity/TrendData.java`
- Modify: `backend/src/main/java/com/marketai/backend/mapper/TrendDataMapper.java`
- Modify: `backend/src/main/resources/mapper/TrendDataMapper.xml`

**Interfaces:**
- Produces:
  - `DataSourceMapper extends BaseMapper<DataSourceInfo>`
  - `DataSourceUserConfigMapper extends BaseMapper<DataSourceUserConfig>`
  - `DataSyncLogMapper extends BaseMapper<DataSyncLog>`
  - `TrendDataMapper.selectAvgConfidence(@Param("sourceId") Long sourceId, @Param("startDate") LocalDate startDate) : BigDecimal`
  - `DataSourceInfo` 常量：`STATUS_HEALTHY/WARNING/ERROR/DISABLED`

- [ ] **Step 1: 创建三个实体，字段严格按设计文档 6.1**

`DataSourceInfo` 加常量：

```java
public static final String STATUS_HEALTHY = "healthy";
public static final String STATUS_WARNING = "warning";
public static final String STATUS_ERROR = "error";
public static final String STATUS_DISABLED = "disabled";
```

三个实体都使用 `@Data @Builder @NoArgsConstructor @AllArgsConstructor` 和 `@TableName`；JSON 列用 `String`，不加 TypeHandler。

- [ ] **Step 2: 创建三个 Mapper**

都只继承 `BaseMapper<T>`，加 `@Mapper`。

- [ ] **Step 3: 扩展 `TrendData`**

增加：

```java
private Long sourceId;
private String rawData;
private BigDecimal confidence;
```

- [ ] **Step 4: 扩展 `TrendDataMapper` 与 XML**

接口增加：

```java
BigDecimal selectAvgConfidence(@Param("sourceId") Long sourceId,
                               @Param("startDate") LocalDate startDate);
```

XML 增加：

```xml
<select id="selectAvgConfidence" resultType="java.math.BigDecimal">
    SELECT AVG(confidence) FROM trend_data
    WHERE confidence IS NOT NULL
      AND data_date &gt;= #{startDate}
    <if test="sourceId != null">AND source_id = #{sourceId}</if>
</select>
```

同时把 `insertIgnoreBatch` 的列改为：

```sql
(project_id, keyword, source, source_id, metric_type, value, data_date, raw_data, confidence, created_at)
```

值依次为 `#{item.projectId}, #{item.keyword}, #{item.source}, #{item.sourceId}, ...`。

- [ ] **Step 5: 编译验证**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: `BUILD SUCCESS`

---

### Task 4: 配置属性与 AES 加密（TDD）

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/registry/DataSourceConfig.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/crypto/ConfigCryptoServiceTest.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/crypto/ConfigCryptoService.java`

**Interfaces:**
- Produces:
  ```java
  public ConfigCryptoService(DataSourceConfig config, Environment environment)
  public String encrypt(String plaintext)
  public String decrypt(String value)
  public Map<String,Object> encryptSensitive(Map<String,Object> config)
  public Map<String,Object> decryptSensitive(Map<String,Object> config)
  public Map<String,Object> maskSensitive(Map<String,Object> config)
  public static boolean isSensitiveKey(String key)
  ```

- [ ] **Step 0: 创建 `DataSourceConfig` 属性类**

按 Task 5 的 Interfaces 定义创建属性类；本任务只需要 `encryptionKey`、`healthCheckIntervalMs`、`syncSemaphorePermits`、`sources` 四个字段和 `SourceDefault` 嵌套类。

- [ ] **Step 1: 写失败测试**

测试类用 `@ExtendWith(MockitoExtension.class)` 或普通 JUnit；不要启动 Spring。关键断言：

```java
private ConfigCryptoService newService(String key) {
    DataSourceConfig cfg = new DataSourceConfig();
    cfg.setEncryptionKey(key);
    return new ConfigCryptoService(cfg, new MockEnvironment());
}

@Test
void shouldEncryptAndDecrypt() {
    String key = Base64.getEncoder().encodeToString(new byte[32]);
    ConfigCryptoService svc = newService(key);
    String cipher = svc.encrypt("sk-1234567890");
    assertThat(cipher).startsWith("enc:v1:");
    assertThat(cipher).doesNotContain("sk-1234567890");
    assertThat(svc.decrypt(cipher)).isEqualTo("sk-1234567890");
}

@Test
void shouldUseRandomIv() {
    String key = Base64.getEncoder().encodeToString(new byte[32]);
    ConfigCryptoService svc = newService(key);
    assertThat(svc.encrypt("same")).isNotEqualTo(svc.encrypt("same"));
}

@Test
void shouldReturnPlaintextAsIs() {
    ConfigCryptoService svc = newService(Base64.getEncoder().encodeToString(new byte[32]));
    assertThat(svc.decrypt("plain")).isEqualTo("plain");
}

@Test
void shouldEncryptNestedSensitiveFieldsOnly() {
    ConfigCryptoService svc = newService(Base64.getEncoder().encodeToString(new byte[32]));
    Map<String,Object> input = Map.of(
        "base_url", "https://example.com",
        "auth", Map.of("api_key", "secret-1", "region", "cn"),
        "list", List.of(Map.of("password", "p@ss"))
    );
    Map<String,Object> encrypted = svc.encryptSensitive(input);
    assertThat((String) encrypted.get("base_url")).isEqualTo("https://example.com");
    Map<String,Object> auth = (Map<String,Object>) encrypted.get("auth");
    assertThat((String) auth.get("api_key")).startsWith("enc:v1:");
    assertThat((String) auth.get("region")).isEqualTo("cn");
}

@Test
void shouldMaskSecrets() {
    ConfigCryptoService svc = newService(Base64.getEncoder().encodeToString(new byte[32]));
    Map<String,Object> input = Map.of("api_key", "abcdefgh", "password", "1234", "empty", "");
    Map<String,Object> masked = svc.maskSensitive(input);
    assertThat(masked.get("api_key")).isEqualTo("abcd****");
    assertThat(masked.get("password")).isEqualTo("****");
    assertThat(masked.get("empty")).isEqualTo("");
}

@Test
void shouldMaskUndecryptableAsStars() {
    ConfigCryptoService svc = newService(Base64.getEncoder().encodeToString(new byte[32]));
    assertThat(svc.maskSensitive(Map.of("api_key", "enc:v1:not-valid"))).containsEntry("api_key", "****");
}

@Test
void shouldRejectInvalidKeyLength() {
    assertThatThrownBy(() -> newService(Base64.getEncoder().encodeToString(new byte[16])))
        .isInstanceOf(IllegalArgumentException.class);
}

@Test
void shouldFailInProdWithoutKey() {
    DataSourceConfig cfg = new DataSourceConfig();
    cfg.setEncryptionKey("");
    MockEnvironment env = new MockEnvironment();
    env.setActiveProfiles("prod");
    assertThatThrownBy(() -> new ConfigCryptoService(cfg, env))
        .isInstanceOf(IllegalStateException.class);
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ConfigCryptoServiceTest`
Expected: FAIL，类不存在。

- [ ] **Step 3: 实现 `ConfigCryptoService`**

固定参数：

- `ALGORITHM = "AES/GCM/NoPadding"`
- `IV_LENGTH = 12`
- `TAG_BITS = 128`
- `PREFIX = "enc:v1:"`
- 敏感 key 正则：`(?i).*(api[_-]?key|access[_-]?key|secret|token|password).*`
- 空密钥时：`prod` profile 抛 `IllegalStateException`；否则用 `SHA-256("marketai-dev-only")` 生成开发密钥并 `log.warn`。
- `encryptSensitive/decryptSensitive` 递归处理 `Map`、`List`、`String`；空字符串不加密。
- `maskSensitive` 对敏感键：`decrypt` 成功则取明文，失败返回 `"****"`；长度 ≤ 4 返回 `"****"`，否则前 4 位 + `"****"`；空串原样。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=ConfigCryptoServiceTest`
Expected: PASS

---

### Task 5: 连接器注册中心（TDD）

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/registry/DataSourceRegistryTest.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/registry/DataSourceRegistry.java`

**Interfaces:**
- Consumes:
  ```java
  @ConfigurationProperties(prefix = "marketai.datasource")
  public class DataSourceConfig {
      private int healthCheckIntervalMs = 300_000;
      private int syncSemaphorePermits = 5;
      private String encryptionKey = "";
      private List<SourceDefault> sources = new ArrayList<>();
      public static class SourceDefault {
          private String code; private String name; private String category;
          private boolean enabled; private int syncIntervalHours = 6;
          private Map<String,Object> config = new LinkedHashMap<>();
      }
  }
  ```
- Produces:
  ```java
  @Component
  public class DataSourceRegistry implements ApplicationRunner {
      public DataSourceRegistry(List<DataSourceConnector> connectors,
                                DataSourceMapper dataSourceMapper,
                                DataSourceConfig dataSourceConfig,
                                ObjectMapper objectMapper)
      public Optional<DataSourceConnector> getConnector(String code)
      public Map<String, DataSourceConnector> getAllConnectors()
      public boolean hasConnector(String code)
      public void run(ApplicationArguments args)
  }
  ```

- [ ] **Step 1: 写失败测试**

测试用两个假的连接器（Mockito mock，`getSourceName()` 返回 `weibo`/`baidu_index`），`DataSourceConfig` 里放同两个 code 加一个 `google_trends`，`DataSourceMapper.selectList(any())` 返回已存在的 `weibo` 行。断言：

- `getConnector("weibo")` 存在；`getConnector("missing")` 为空。
- `getAllConnectors()` 大小为 2。
- `run(null)` 后 `insert` 恰好被调用两次，分别插入 `baidu_index`（`status=healthy`）和 `google_trends`（`status=disabled`，因为默认 enabled=false）。
- 已存在的 `weibo` 不再插入。
- `selectList` 抛异常时 `run(null)` 不抛异常。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=DataSourceRegistryTest`
Expected: FAIL，类不存在。

- [ ] **Step 3: 实现 `DataSourceRegistry`**

实现要点：

- `DataSourceConfig` 已在 Task 4 创建，本任务直接注入。
- Registry 构造时用 `Collectors.toMap(DataSourceConnector::getSourceName, Function.identity())`，重复 code 时保留第一个并 WARN。
- Registry 构造参数包含 `ObjectMapper`，用于把默认 `config` 序列化为 JSON 字符串。
- `run()` 查询全部 code，按 `dataSourceConfig.getSources()` 补齐缺失行：
  - `status = enabled ? "healthy" : "disabled"`
  - `config = objectMapper.writeValueAsString(defaults.config)`；序列化失败写 `"{}"` 并 WARN。
  - 数据库异常只 `log.error`，不重新抛出。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=DataSourceRegistryTest`
Expected: PASS

---

### Task 6: 健康检查与降频档位（TDD）

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/health/HealthCheckerTest.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/health/HealthChecker.java`

**Interfaces:**
- Produces:
  ```java
  @Component
  public class HealthChecker {
      public HealthChecker(DataSourceMapper dataSourceMapper, DataSourceRegistry registry)
      @Scheduled(fixedRateString = "${marketai.datasource.health-check-interval-ms:300000}")
      public void checkAll()
      public void recordFailure(Long sourceId)
      public void recordSuccess(Long sourceId)
      public int getFailureCount(Long sourceId)
      public int getBackoffTier(Long sourceId) // min(failureCount / 3, 2)
  }
  ```

- [ ] **Step 1: 写失败测试**

关键用例：

```java
@Test
void shouldMoveWarningThenErrorAfterThreeFailures() {
    DataSourceInfo source = enabledSource(1L, "weibo");
    when(dataSourceMapper.selectList(any())).thenReturn(List.of(source));
    DataSourceConnector connector = mock(DataSourceConnector.class);
    when(registry.getConnector("weibo")).thenReturn(Optional.of(connector));
    when(connector.healthCheck()).thenReturn(false);

    checker.checkAll(); // status=warning
    checker.checkAll(); // status=warning
    checker.checkAll(); // status=error

    ArgumentCaptor<DataSourceInfo> captor = ArgumentCaptor.forClass(DataSourceInfo.class);
    verify(dataSourceMapper, times(3)).updateById(captor.capture());
    assertThat(captor.getAllValues().get(0).getStatus()).isEqualTo("warning");
    assertThat(captor.getAllValues().get(1).getStatus()).isEqualTo("warning");
    assertThat(captor.getAllValues().get(2).getStatus()).isEqualTo("error");
    assertThat(checker.getFailureCount(1L)).isEqualTo(3);
    assertThat(checker.getBackoffTier(1L)).isEqualTo(1);
}

@Test
void shouldResetOnSuccess() {
    // 先 recordFailure 三次，再让 healthCheck() 返回 true，调用 checkAll()
    // 断言 status=healthy、failureCount=0、backoffTier=0
}

@Test
void shouldSkipDisabled() {
    // enabled=false，verify(connector, never()).healthCheck()
}

@Test
void shouldMarkErrorWhenConnectorMissing() {
    // registry 返回 empty，checkAll 后 status=error
}

@Test
void shouldContinueAfterSourceException() {
    // 两个源，第一个 healthCheck 抛异常，第二个仍被调用
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=HealthCheckerTest`
Expected: FAIL，类不存在。

- [ ] **Step 3: 实现 `HealthChecker`**

- `failureCounts` 用 `ConcurrentHashMap<Long, AtomicInteger>`。
- `checkAll()` 查询 `enabled=true`；每个源独立 try/catch。
- 连接器缺失或 `healthCheck()` 返回 false/抛异常都算失败。
- 每次检查更新 `lastHealthCheckAt` 和 `status`，调用 `updateById`。
- 失败 1-2 次 `warning`，≥3 次 `error`；成功 `healthy` 并清零。
- `getBackoffTier` 返回 `Math.min(count / 3, 2)`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=HealthCheckerTest`
Expected: PASS

---

### Task 7: 同步日志与统计（TDD）

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/SyncLoggerTest.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/SyncLogger.java`

**Interfaces:**
- Produces:
  ```java
  @Component
  public class SyncLogger {
      public SyncContext start(Long sourceId, Long projectId, String syncType)
      public void finish(SyncContext ctx, int records, String status, String errorMessage)
      public Page<DataSyncLog> getRecentLogs(int page, int size, Long sourceId,
                                             Long projectId, String status,
                                             Collection<Long> allowedProjectIds)
      public SourceStats getSourceStats(Long sourceId, int days)
      public static class SyncContext { sourceId, projectId, syncType, startedAt }
      public static class SourceStats { total, success, failed, partial, records,
                                        successRate, avgDurationMs, avgConfidence }
  }
  ```

- [ ] **Step 1: 写失败测试**

```java
@Test
void shouldWriteCompletedLog() {
    SyncLogger.SyncContext ctx = logger.start(7L, 100L, "manual");
    logger.finish(ctx, 12, "success", null);

    ArgumentCaptor<DataSyncLog> captor = ArgumentCaptor.forClass(DataSyncLog.class);
    verify(logMapper).insert(captor.capture());
    DataSyncLog log = captor.getValue();
    assertThat(log.getSourceId()).isEqualTo(7L);
    assertThat(log.getProjectId()).isEqualTo(100L);
    assertThat(log.getSyncType()).isEqualTo("manual");
    assertThat(log.getStatus()).isEqualTo("success");
    assertThat(log.getRecordsCount()).isEqualTo(12);
    assertThat(log.getDurationMs()).isGreaterThanOrEqualTo(0);
    assertThat(log.getStartedAt()).isNotNull();
    assertThat(log.getCompletedAt()).isNotNull();
}

@Test
void shouldAggregateStats() {
    // logMapper.selectList 返回 3 条：success/partial/failed
    // trendDataMapper.selectAvgConfidence(7L, start) 返回 0.80
    // 断言 successRate=1/3、records 求和、avgConfidence=0.80
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=SyncLoggerTest`
Expected: FAIL。

- [ ] **Step 3: 实现 `SyncLogger`**

- `finish` 用 `Duration.between(ctx.startedAt, now).toMillis()`。
- `getRecentLogs`：`LambdaQueryWrapper`，按 `startedAt DESC`；`allowedProjectIds != null` 时加 `in(DataSyncLog::getProjectId, allowedProjectIds)`。
- `getSourceStats`：查询 `startedAt >= now.minusDays(days)` 的日志，在 Java 中聚合；`avgConfidence` 调 `trendDataMapper.selectAvgConfidence(sourceId, LocalDate.now().minusDays(days))`；为 null 时用 `BigDecimal.ZERO`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=SyncLoggerTest`
Expected: PASS

---

### Task 8: 数据源管理服务（TDD）

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/dto/ResolvedSource.java`
- Modify: `backend/src/main/java/com/marketai/backend/common/ResultCode.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/datasource/UpdateDataSourceConfigRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/datasource/UpdateUserDataSourceRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/datasource/ToggleDataSourceRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/DataSourceVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/UserDataSourceVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/SyncLogVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/DataSourceStatsVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/datasource/DataSourceTestResultVO.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/DataSourceManagementServiceTest.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceManagementService.java`

**Interfaces:**
- Produces:
  ```java
  @Data @Builder
  public class ResolvedSource {
      private DataSourceInfo source;
      private DataSourceConnector connector;
      private Map<String,Object> config;
      private boolean enabled;
  }
  ```
  ```java
  @Service
  public class DataSourceManagementService {
      public List<DataSourceVO> listAll()
      public List<UserDataSourceVO> listMy(Long userId)
      public DataSourceVO updateGlobalConfig(String code, UpdateDataSourceConfigRequest req)
      public UserDataSourceVO updateMyConfig(Long userId, String code, UpdateUserDataSourceRequest req)
      public DataSourceTestResultVO test(String code)
      public DataSourceVO toggle(String code, boolean enabled)
      public Optional<ResolvedSource> resolve(String code, Long userId)
      public DataSourceInfo requireSource(String code)
      public void assertProjectOwner(Long userId, Long projectId)
      public Page<SyncLogVO> listLogs(Long userId, boolean admin, int page, int size,
                                      Long sourceId, Long projectId, String status)
      public DataSourceStatsVO stats(int days)
  }
  ```

- [ ] **Step 1: 在 `ResultCode` 加 6xxx 段，并创建 VO、请求 DTO 与 `ResolvedSource`**

在竞品模块后加：

```java
// 数据源模块 6xxx
DATASOURCE_NOT_FOUND(6001, "数据源不存在"),
DATASOURCE_CONNECTOR_MISSING(6002, "该数据源连接器尚未实现"),
DATASOURCE_CONFIG_INVALID(6003, "数据源配置不合法"),
DATASOURCE_SYNC_RUNNING(6004, "该数据源正在同步中"),
DATASOURCE_CRYPTO_ERROR(6005, "数据源配置加解密失败"),
DATASOURCE_DISABLED(6006, "数据源已禁用");
```

三个请求 DTO：

- `UpdateDataSourceConfigRequest`：`Map<String,Object> config; Integer syncIntervalHours;`
- `UpdateUserDataSourceRequest`：`Boolean enabled; Map<String,Object> customConfig;`
- `ToggleDataSourceRequest`：`Boolean enabled;`

`DataSourceVO` 字段：`id, code, name, category, enabled, syncIntervalHours, status, lastHealthCheckAt, lastSyncAt, config, connectorAvailable`。

`UserDataSourceVO` 字段：`code, name, category, enabled, userEnabled, hasCustomConfig, customConfig, effectiveEnabled`。

`SyncLogVO` 字段：`id, sourceId, sourceCode, projectId, syncType, status, recordsCount, errorMessage, durationMs, startedAt, completedAt`。

`DataSourceTestResultVO`：`boolean healthy, long latencyMs, String message`。

`DataSourceStatsVO` 用嵌套静态类：

```java
int enabledSourceCount; int errorSourceCount;
Today today; Period last7Days; List<SourceItem> sources;
static class Today { long syncs; long success; long failed; }
static class Period { double successRate; long records; BigDecimal avgConfidence; }
static class SourceItem { String code; String status; LocalDateTime lastSyncAt;
                          long todaySyncs; BigDecimal avgConfidence; }
```

- [ ] **Step 2: 写失败测试**

测试构造 `DataSourceManagementService`，mock 掉 mappers、registry、crypto、syncLogger、trendDataMapper；`ObjectMapper` 用真实实例。关键用例：

```java
@Test
void shouldMergeUserConfigOverGlobal() {
    DataSourceInfo source = source(1L, "weibo", true, "{\"base_url\":\"global\",\"api_key\":\"g\"}");
    DataSourceUserConfig userCfg = userConfig(1L, 1L, true, "{\"api_key\":\"u\"}");
    when(dataSourceMapper.selectOne(any())).thenReturn(source);
    when(userConfigMapper.selectOne(any())).thenReturn(userCfg);
    when(crypto.decryptSensitive(any())).thenAnswer(inv -> inv.getArgument(0));
    when(registry.getConnector("weibo")).thenReturn(Optional.of(mock(DataSourceConnector.class)));

    ResolvedSource resolved = service.resolve("weibo", 1L).orElseThrow();
    assertThat(resolved.isEnabled()).isTrue();
    assertThat(resolved.getConfig()).containsEntry("base_url", "global")
                                    .containsEntry("api_key", "u");
}

@Test
void shouldDisableWhenUserDisabled() {
    // 全局 enabled=true，用户 enabled=false
    // assertThat(resolved.isEnabled()).isFalse()
}

@Test
void shouldFallbackToGlobalWithoutUserRow() {
    // userConfigMapper 返回 null，规则同全局
}

@Test
void shouldRejectEnablingUnsupportedSource() {
    // source.enabled=false，registry 无连接器
    // assertThatThrownBy(() -> service.toggle("google_trends", true))
    //   .extracting("code").isEqualTo(6002)
}

@Test
void shouldMaskConfigInListAll() {
    // crypto.maskSensitive 返回带 **** 的 Map
    // 断言 VO.config 不含明文 Key
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=DataSourceManagementServiceTest`
Expected: FAIL。

- [ ] **Step 4: 实现 `DataSourceManagementService`**

实现要点：

- 依赖：`DataSourceMapper`、`DataSourceUserConfigMapper`、`ProjectMapper`、`DataSourceRegistry`、`ConfigCryptoService`、`SyncLogger`、`TrendDataMapper`、`ObjectMapper`。
- `resolve`：
  1. 按 code 查源，不存在返回 empty。
  2. `userId != null` 时查用户配置。
  3. `enabled = source.enabled && (userConfig == null || userConfig.enabled)`。
  4. 全局 config 解密 + 用户 customConfig 解密后浅合并。
  5. 连接器从 registry 取，可能为 null。
- `updateGlobalConfig`：`requireSource` → 校验 `syncIntervalHours` 在 1-168 → `encryptSensitive` → 序列化 → `updateById` → 返回脱敏 VO。
- `updateMyConfig`：`requireSource` → 查询用户行，不存在则新建 → 加密 `customConfig` → 保存 → 返回 VO。
- `toggle`：启用时若无连接器抛 6002；`status = enabled ? healthy : disabled`。
- `test`：resolve global（userId=null），无连接器抛 6002；计时调用 `connector.healthCheck(config)`；异常返回 `healthy=false`。
- `assertProjectOwner`：项目不存在抛 2001，非本人抛 2002。
- `listAll/listMy`：配置一律脱敏；`listMy` 对没有用户行的源给出 `userEnabled=true, hasCustomConfig=false, effectiveEnabled=global.enabled`。
- `listLogs`：管理员不加项目过滤；普通用户先查自己的项目 ID，空列表直接返回空页；传入 `projectId` 时先校验归属。
- `stats`：今日按 `LocalDate.now()` 统计；7 天成功率与平均可信度；逐源调用 `syncLogger.getSourceStats`。
- 配置 JSON 解析失败：写接口抛 6003，读接口 WARN 后按空 Map 处理。

- [ ] **Step 5: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=DataSourceManagementServiceTest`
Expected: PASS

---

### Task 9: 连接器配置重载与队列字段（TDD）

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/DataSourceConnector.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/dto/TrendDataPoint.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/WeiboHotConnector.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/impl/BaiduIndexConnector.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorQueue.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/dto/SyncProgressMessage.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/SyncProgressWebSocketHandler.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorQueueTest.java`

**Interfaces:**
- Produces:
  ```java
  default List<TrendDataPoint> fetch(String keyword, LocalDate startDate, LocalDate endDate,
                                     Map<String,Object> config)
  default boolean healthCheck(Map<String,Object> config)
  ```
  `TrendDataPoint` 增加 `Long sourceId; String rawData; BigDecimal confidence;`
  `CollectorQueue.enqueue(TrendDataPoint)` 写入上述字段。
  ```java
  @Component
  public class SyncProgressWebSocketHandler extends TextWebSocketHandler {
      public SyncProgressWebSocketHandler(ObjectMapper objectMapper)
      public void broadcast(SyncProgressMessage message)
  }
  ```

- [ ] **Step 1: 写失败测试 `CollectorQueueTest`**

```java
@Test
void shouldWriteNewColumnsEvenWhenNullable() {
    when(redisTemplate.opsForList()).thenReturn(listOps);
    when(listOps.leftPop("queue:trend_data"))
        .thenReturn(json1, json2, null); // json1 含新字段，json2 不含
    // 调用 queue.consume()
    // 捕获 insertIgnoreBatch 的 List<TrendData>
    // 断言第一条 sourceId/rawData/confidence 正确
    // 第二条 sourceId/rawData/confidence 为 null 且不抛异常
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=CollectorQueueTest`
Expected: FAIL（字段不存在或为 null）。

- [ ] **Step 3: 修改接口、DTO、连接器与队列**

- `DataSourceConnector` 加两个 default 重载（设计文档 4.2）。
- `TrendDataPoint` 加三个字段。
- 创建 `SyncProgressMessage`（字段见设计文档第 9 节）和 `SyncProgressWebSocketHandler`（只含连接集合与 `broadcast`；握手认证在 Task 12 补）。
- `WeiboHotConnector`：
  - 原 `fetch(...)` 委托到 `fetch(..., Map.of())`。
  - 新 `fetch(..., config)` 读取 `base_url`，传给 `fetchSingleDay` 和 `fetchWithRetry`。
  - `healthCheck()` 委托 `healthCheck(Map.of())`；新方法读取 `base_url`。
  - 数据点设置 `confidence = BigDecimal.ONE`，`rawData` 为命中的微博条目 JSON（无命中时为 null）。
- `BaiduIndexConnector`：数据点设置 `confidence = new BigDecimal("0.60")`（Mock 数据）。
- `CollectorQueue.consume()` 构造 `TrendData` 时写入 `sourceId/rawData/confidence`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=CollectorQueueTest`
Expected: PASS

---

### Task 10: 采集主流程（TDD）

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorServiceTest.java`
- Rewrite: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorService.java`

**Interfaces:**
- Produces:
  ```java
  @Service
  public class CollectorService {
      public CollectorService(DataSourceManagementService managementService,
                              DataSourceRegistry registry,
                              DataSourceMapper dataSourceMapper,
                              ProjectMapper projectMapper,
                              CollectorQueue collectorQueue,
                              SyncLogger syncLogger,
                              HealthChecker healthChecker,
                              SyncProgressWebSocketHandler progressHandler,
                              DataSourceConfig dataSourceConfig)
      public boolean triggerSourceAsync(String code, String syncType)
      public boolean triggerProjectSourceAsync(Long projectId, String code, String syncType)
      public void collectSourceForAllProjects(String code, String syncType)
      public void collectForProject(Long projectId)
      public void collectFromSource(String code, Long projectId,
                                    List<String> keywords, String syncType)
  }
  ```

- [ ] **Step 1: 写失败测试**

测试手动构造 `CollectorService`；把 `DataSourceConfig.syncSemaphorePermits` 设为 5；用 `ReflectionTestUtils.setField(service, "retryBackoffMs", 0L)` 关掉退避等待。

```java
@Test
void shouldPassResolvedConfigToConnector() {
    // 项目 100，owner 1，keywords=["AI客服"]
    // resolve 返回 enabled=true、config={"base_url":"custom"}、connector mock
    // connector.fetch("AI客服", start, end, config) 返回 1 个点
    // 调用 collectSourceForAllProjects("weibo","manual")
    // verify collectorQueue.enqueue(point)，point.projectId=100、sourceId=1
    // verify syncLogger.finish(ctx, 1, "success", null)
}

@Test
void shouldSkipWhenUserDisabledSource() {
    // resolve 返回 enabled=false
    // verify(connector, never()).fetch(any(), any(), any(), any())
}

@Test
void shouldRecordPartialWhenSomeKeywordsFail() {
    // 项目有两个关键词，第一个抛异常（重试 3 次），第二个成功（1 次）
    // fetch 共调用 4 次
    // verify syncLogger.finish(..., 1, "partial", contains("AI客服"))
}

@Test
void shouldMarkFailedWhenAllKeywordsFail() {
    // 连接器始终抛异常，retryBackoffMs=0
    // verify syncLogger.finish(ctx, 0, "failed", ...)
    // verify healthChecker.recordFailure(1L)
}

@Test
void shouldMarkFailedWhenConnectorMissing() {
    // resolve 返回 connector=null
    // verify syncLogger.finish(ctx, 0, "failed", contains("连接器"))
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=CollectorServiceTest`
Expected: FAIL。

- [ ] **Step 3: 实现 `CollectorService`**

要点：

- `Semaphore` 用 `dataSourceConfig.getSyncSemaphorePermits()` 初始化；`retryBackoffMs` 默认 1000。
- `running` 用 `ConcurrentHashMap.newKeySet()`。
- `triggerSourceAsync`：`running.add(code)` 成功才启动虚拟线程；线程内调用 `collectSourceForAllProjects`，`finally` 移除。返回是否启动。
- `triggerProjectSourceAsync`：`running.add(code + ":" + projectId)` 成功才启动虚拟线程；线程内查项目并调用 `collectFromSource(code, projectId, project.getKeywords(), syncType)`，`finally` 移除。项目不存在返回 false。
- `collectSourceForAllProjects`：
  1. `requireSource` 取源；无连接器时写 `failed` 日志、`recordFailure`、广播失败，直接返回。
  2. 获取信号量；更新 `last_sync_at = now`。
  3. 查询 `status=1` 的项目。
  4. 计算 `total`（所有项目关键词数）。
  5. 逐项目 `resolve(code, project.userId)`；`!enabled || connector == null` 跳过。
  6. 逐关键词 `fetchWithRetry`；成功则填 `projectId/sourceId`，`confidence` 为 null 时设 `1.00`，入队；`processed++`；广播 `sync_progress`。
  7. 汇总 `success/partial/failed`；`SyncLogger.finish`；成功 `recordSuccess`，失败 `recordFailure`；广播完成；`finally` 释放信号量。
- `collectForProject`：查项目；遍历启用源，逐个调用 `collectFromSource(code, projectId, keywords, "manual")`。
- `collectFromSource`：解析项目 owner 的配置；获取信号量；写带 `projectId` 的日志；逻辑同上。
- `fetchWithRetry`：最多 3 次；第 1、2 次失败后 `Thread.sleep(retryBackoffMs * attempt)`；最后一次失败抛异常。
- 所有异常在源/项目/关键词级别捕获，不向调用方抛出（除 `requireSource` 的 6001）。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=CollectorServiceTest`
Expected: PASS

---

### Task 11: 定时调度（TDD）

**Files:**
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/CollectorSchedulerTest.java`
- Rewrite: `backend/src/main/java/com/marketai/backend/ai/datasource/CollectorScheduler.java`

**Interfaces:**
- Produces:
  ```java
  @Component
  public class CollectorScheduler {
      public CollectorScheduler(DataSourceMapper dataSourceMapper,
                                CollectorService collectorService,
                                HealthChecker healthChecker)
      @Scheduled(fixedDelay = 60_000)
      public void syncDueSources()
      boolean isDue(DataSourceInfo source, LocalDateTime now) // package-private，供测试
  }
  ```

- [ ] **Step 1: 写失败测试**

```java
@Test
void shouldBeDueWhenNeverSynced() {
    assertThat(scheduler.isDue(source(null, 6), LocalDateTime.now())).isTrue();
}

@Test
void shouldNotBeDueBeforeInterval() {
    assertThat(scheduler.isDue(source(now().minusHours(1), 6), now())).isFalse();
}

@Test
void shouldBeDueAfterInterval() {
    assertThat(scheduler.isDue(source(now().minusHours(7), 6), now())).isTrue();
}

@Test
void shouldApplyBackoffTier() {
    when(healthChecker.getBackoffTier(1L)).thenReturn(1); // 12h
    assertThat(scheduler.isDue(source(now().minusHours(7), 6), now())).isFalse();
    assertThat(scheduler.isDue(source(now().minusHours(13), 6), now())).isTrue();
}

@Test
void shouldTriggerDueSources() {
    when(dataSourceMapper.selectList(any())).thenReturn(List.of(dueSource));
    when(collectorService.triggerSourceAsync("weibo", "scheduled")).thenReturn(true);
    scheduler.syncDueSources();
    verify(collectorService).triggerSourceAsync("weibo", "scheduled");
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=CollectorSchedulerTest`
Expected: FAIL。

- [ ] **Step 3: 实现 `CollectorScheduler`**

- 删除原 6 小时 cron 和 `@PostConstruct` 初始采集。
- `syncDueSources()` 查询 `enabled=true`；对每个源调用 `isDue`；到期则 `collectorService.triggerSourceAsync(code, "scheduled")`。
- `isDue`：`lastSyncAt == null` 返回 true；`effectiveHours = min(24, max(1, syncIntervalHours) * (1 << healthChecker.getBackoffTier(id)))`；`!lastSyncAt.plusHours(effectiveHours).isAfter(now)`。
- 单个源异常只记日志，继续下一个。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=CollectorSchedulerTest`
Expected: PASS

---

### Task 12: WebSocket 进度推送

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/SyncProgressWebSocketHandler.java`（Task 9 已创建，补连接生命周期）
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketAuthInterceptor.java`
- Create: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java`
- Create: `backend/src/test/java/com/marketai/backend/ai/datasource/ws/WebSocketAuthInterceptorTest.java`
- Modify: `backend/src/main/java/com/marketai/backend/config/SecurityConfig.java`

**Interfaces:**
- Produces:
  ```java
  @Component
  public class WebSocketAuthInterceptor implements HandshakeInterceptor {
      public WebSocketAuthInterceptor(JwtUtils jwtUtils,
                                      RedisTemplate<String,Object> redisTemplate,
                                      UserMapper userMapper)
      @Override public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                               WebSocketHandler wsHandler, Map<String,Object> attributes)
  }
  ```

- [ ] **Step 1: 写失败测试 `WebSocketAuthInterceptorTest`**

```java
@Test
void shouldAcceptValidToken() {
    when(jwtUtils.validateToken("abc")).thenReturn(true);
    when(jwtUtils.getUserIdFromToken("abc")).thenReturn(1L);
    when(redisTemplate.opsForValue()).thenReturn(valueOps);
    when(valueOps.get("token:1")).thenReturn("abc");
    when(userMapper.selectById(1L)).thenReturn(userWithStatus(1));

    MockHttpServletRequest servletRequest = new MockHttpServletRequest("GET", "/ws/datasource-sync");
    servletRequest.setParameter("token", "abc");
    ServerHttpRequest request = new ServletServerHttpRequest(servletRequest);
    ServerHttpResponse response = new ServletServerHttpResponse(new MockHttpServletResponse());
    Map<String,Object> attrs = new HashMap<>();
    boolean ok = interceptor.beforeHandshake(request, response, mock(WebSocketHandler.class), attrs);

    assertThat(ok).isTrue();
    assertThat(attrs).containsEntry("userId", 1L);
}

@Test
void shouldRejectMissingToken() { ... assertThat(ok).isFalse(); }

@Test
void shouldRejectTokenMismatch() {
    // Redis 返回 "other"
    // assertThat(ok).isFalse();
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=WebSocketAuthInterceptorTest`
Expected: FAIL。

- [ ] **Step 3: 实现 WebSocket 相关类**

- 补全 Handler：`sessions` 用 `ConcurrentHashMap.newKeySet()`；`afterConnectionEstablished`/`afterConnectionClosed` 维护会话；`broadcast` 序列化后遍历会话，`synchronized (session)` 发送；失败移除并 `log.debug`。
- 拦截器：从 `request.getURI().getQuery()` 或 `UriComponentsBuilder` 取 `token`；校验 JWT、Redis 一致、用户存在且 `status != 0`；`attributes.put("userId", userId)`。
- 配置：`@EnableWebSocket`，注册 `/ws/datasource-sync`，加拦截器，`setAllowedOriginPatterns("*")`。
- `SecurityConfig` 增加 `.requestMatchers("/ws/**").permitAll()`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=WebSocketAuthInterceptorTest`
Expected: PASS

---

### Task 13: V2 接口

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/controller/DataSourceV2Controller.java`

**Interfaces:**
- Consumes:
  ```java
  // Task 8 已定义的 6xxx
  DATASOURCE_NOT_FOUND(6001), DATASOURCE_CONNECTOR_MISSING(6002),
  DATASOURCE_CONFIG_INVALID(6003), DATASOURCE_SYNC_RUNNING(6004),
  DATASOURCE_CRYPTO_ERROR(6005), DATASOURCE_DISABLED(6006)
  ```
- Produces:
  ```java
  @RestController
  @RequestMapping("/api/v2/datasources")
  public class DataSourceV2Controller {
      // 依赖 DataSourceManagementService、CollectorService
  }
  ```

- [ ] **Step 1: 创建 `DataSourceV2Controller`**

请求 DTO 与 6xxx 错误码已在 Task 8 创建，本任务直接复用。

映射：

- `@GetMapping` → `listAll`
- `@GetMapping("/my")` → `listMy`
- `@PutMapping("/{code}/config")` → 管理员；`updateGlobalConfig`
- `@PutMapping("/{code}/my")` → 登录用户；`updateMyConfig`
- `@PostMapping("/{code}/test")` → 管理员；`test`
- `@PostMapping("/{code}/enable")` → 管理员；`toggle`
- `@PostMapping("/{code}/sync")` → 登录用户；带 `projectId` 时校验归属并调用 `collectorService.triggerProjectSourceAsync`，不带时仅管理员可全量触发
- `@GetMapping("/sync-logs")` → 登录用户；管理员看全部，普通用户看自己项目
- `@GetMapping("/stats")` → 登录用户；`days` 默认 7

权限方法：

```java
private void checkAuth(User user)
private boolean isAdmin(User user)
private void checkAdmin(User user)
```

`sync` 在触发前先调用 `managementService.resolve(code, userId)`：不存在返回 6001，`enabled=false` 返回 6006；`triggerSourceAsync`/`triggerProjectSourceAsync` 返回 false 时返回 6004。

- [ ] **Step 2: 编译验证**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: `BUILD SUCCESS`

---

### Task 14: 文档与全量验证

**Files:**
- Modify: `docs/03-api-design.md`
- Modify: `CLAUDE.md`（仅在实现完成后补充多数据源模块说明；不改无关段落）

- [ ] **Step 1: 在 `docs/03-api-design.md` 增加 `/api/v2/datasources` 小节**

写清 9 个接口、权限、请求/响应示例、6xxx 错误码。修正文末已有的「成功 code=200 / 40401」旧示例，统一为 `code=0` 与 6001 等新错误码。

- [ ] **Step 2: 在 `CLAUDE.md` 的「数据采集与仪表盘」后补一段**

说明：

- `data_sources` / `data_source_user_config` / `data_sync_logs` 的职责。
- 用户配置按项目所有者生效。
- 60 秒 tick 与健康降频。
- AES 密钥环境变量 `DATASOURCE_ENCRYPTION_KEY`。
- 新增连接器只需实现 `DataSourceConnector`，无需改注册中心。

- [ ] **Step 3: 运行全部单元测试**

Run: `cd backend && mvn test`
Expected: 所有测试 PASS，包括现有 5 个测试类与本计划新增的测试类。

- [ ] **Step 4: 运行完整构建**

Run: `cd backend && mvn package`
Expected: `BUILD SUCCESS`，测试全部通过。

- [ ] **Step 5: 自查改动范围**

Run: `git status --short` 与 `git diff --stat`
Expected: 只包含本计划列出的文件；不包含 `1.md`、`application.yml` 中已有的无关修改（如 DeepSeek Key 默认值）以外的改动。若发现无关改动，不要提交，向用户报告。
