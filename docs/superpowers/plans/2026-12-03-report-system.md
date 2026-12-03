# 报告系统数据模型与 CRUD Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为 MarketAI 后端新增报告领域：四张表、blocks 校验、报告 CRUD 与管理员模板管理。

**Architecture:** 新增 `reports` / `report_versions` / `report_schedules` / `report_templates` 四张表；JSON 列以 `String` 存储，由 `ReportBlockValidator` 用 Jackson 解析、校验、序列化。报告按 `user_id` 隔离，模板全局可读、管理员可写。版本/定时/分享本阶段只建表和字段。

**Tech Stack:** Java 21、Spring Boot 3.2.3、MyBatis-Plus 3.5.5、MySQL 8、Jackson、JUnit 5 + Mockito + AssertJ。不新增依赖。

**Spec:** `docs/superpowers/specs/2026-12-03-report-system-design.md`

## Global Constraints

- 所有新接口在 `/api/v1` 下，返回 `Result<T>`，成功 `code=0`；业务异常用 `BusinessException` + `ResultCode`。
- 新增错误码固定为：7001 REPORT_NOT_FOUND、7002 REPORT_FORBIDDEN、7003 REPORT_TEMPLATE_NOT_FOUND、7004 REPORT_TEMPLATE_CODE_EXISTS、7005 REPORT_TEMPLATE_BUILTIN_DELETE、7006 REPORT_TEMPLATE_IN_USE、7007 REPORT_BLOCK_INVALID。
- JSON 列一律存 `String`，用 Jackson 解析；不要新增 TypeHandler，不要新增依赖。
- blocks 上限 200 个、序列化后 UTF-8 上限 1 MiB；合法 type 固定 13 种：`cover,score,trend_chart,bar_chart,pie_chart,radar,table,persona,pain_points,opportunity_grid,ai_insight,rich_text,page_break`。
- 更新语义：未传/null 不修改；`templateCode`、`description` 空字符串清空；`blocks` 传 `[]` 清空；`coverConfig`/`settings` 整体替换；`projectId` 不可修改。
- `settings` 缺失的布尔项按 `true` 补齐；`cover_config` 未传存 `{}`；share_password 哈希永不返回。
- 模板写接口仅管理员（`AdminChecker`）；内置编码 `full_analysis,investor_brief,competitor_quickview` 可改不可删；被报告引用的模板不可删。
- 报告删除 = 归档 `status=archived`；归档不改变 `version`；列表默认排除 archived。
- 表结构必须同时出现在 `db/init.sql`（全新环境）和 `db/migrations/2026-12-03-report-system.sql`（已有库），全部 `CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`，可重复执行。
- 测试风格：纯 Mockito 单元测试，不启动 Spring 上下文；不依赖 MySQL/Redis。
- 注释、校验消息、文档使用中文。
- 不要 stage `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、`frontend/src/types/auto-imports.d.ts`、`frontend/src/types/components.d.ts`；不 push。
- 提交信息结尾必须有：`Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

1. **更新清空语义**：PUT 传空字符串 `templateCode`/`description`、`[]` blocks、显式 null 或缺省，必须按 6.1 的规则区分，不能静默丢失或误清空。测试在 Task 3。
2. **跨用户隔离**：读取/更新/归档他人报告、用他人项目创建报告，必须分别返回 7002/7001/2002，不能泄露数据。测试在 Task 3。
3. **非法 blocks**：未知 type、重复 id/order、负 order、>200 块、>1 MiB、损坏 JSON 必须返回 7007，不能 500。测试在 Task 2。
4. **模板删除保护**：内置模板、被报告引用的模板不可删；编码重复不可创建。测试在 Task 2。
5. **模板复制语义**：创建时 blocks 缺省才复制 `default_blocks`，显式 `[]` 不复制；模板不存在返回 7003。测试在 Task 3。

---

### Task 1: 数据模型、迁移与持久层

**Files:**
- Modify: `backend/src/main/resources/db/init.sql`（末尾追加四张表与种子）
- Create: `backend/src/main/resources/db/migrations/2026-12-03-report-system.sql`
- Create: `backend/src/main/java/com/marketai/backend/entity/Report.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/ReportVersion.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/ReportSchedule.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/ReportTemplate.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportVersionMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportScheduleMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportTemplateMapper.java`
- Modify: `backend/src/main/java/com/marketai/backend/common/ResultCode.java`

**Interfaces:**
- Produces: 实体 `Report`、`ReportVersion`、`ReportSchedule`、`ReportTemplate`；Mapper `ReportMapper extends BaseMapper<Report>` 等四个；错误码 7001–7007。
- Produces: 表名 `reports`、`report_versions`、`report_schedules`、`report_templates`，后续 Service 直接使用。

- [ ] **Step 1: 追加四张表到 `db/init.sql`**

在文件末尾追加（`CREATE TABLE IF NOT EXISTS`，与现有风格一致）：

```sql
-- ============================================================
-- 8. 报告系统
-- ============================================================
CREATE TABLE IF NOT EXISTS `reports` (
    `id`               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '报告主键',
    `user_id`          BIGINT       NOT NULL COMMENT '报告所有者',
    `project_id`       BIGINT       NOT NULL COMMENT '关联项目',
    `title`            VARCHAR(200) NOT NULL COMMENT '报告标题',
    `template_code`    VARCHAR(50)  DEFAULT NULL COMMENT '来源模板编码',
    `description`      TEXT         COMMENT '报告描述',
    `cover_config`     JSON         COMMENT '封面配置: {subtitle,brandLogo,brandColor}',
    `blocks`           JSON         NOT NULL COMMENT '报告内容块数组',
    `settings`         JSON         COMMENT '报告设置: {showDataSources,showCharts,showLogo}',
    `status`           VARCHAR(20)  NOT NULL DEFAULT 'draft' COMMENT 'draft/published/archived',
    `share_token`      VARCHAR(64)  DEFAULT NULL COMMENT '分享 token',
    `share_password`   VARCHAR(255) DEFAULT NULL COMMENT '分享密码 BCrypt 哈希',
    `share_permission` VARCHAR(20)  NOT NULL DEFAULT 'view' COMMENT 'view/comment/edit',
    `version`          INT          NOT NULL DEFAULT 1 COMMENT '编辑版本号',
    `created_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_reports_share_token` (`share_token`),
    KEY `idx_reports_user_updated` (`user_id`, `updated_at`),
    KEY `idx_reports_project` (`project_id`),
    KEY `idx_reports_status` (`status`),
    CONSTRAINT `fk_reports_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_reports_project_id` FOREIGN KEY (`project_id`) REFERENCES `projects`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告主表';

CREATE TABLE IF NOT EXISTS `report_versions` (
    `id`                   BIGINT      NOT NULL AUTO_INCREMENT COMMENT '版本主键',
    `report_id`            BIGINT      NOT NULL COMMENT '报告 ID',
    `version`              INT         NOT NULL COMMENT '报告版本号',
    `blocks`               JSON        NOT NULL COMMENT '该版本完整 blocks 快照',
    `changed_by`           VARCHAR(20) NOT NULL COMMENT 'manual/ai/scheduled',
    `change_description`   TEXT        COMMENT '变更说明',
    `created_by_user_id`   BIGINT      DEFAULT NULL COMMENT '创建者, AI/定时任务可为空',
    `created_at`           DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_versions_report_version` (`report_id`, `version`),
    CONSTRAINT `fk_report_versions_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_report_versions_user_id` FOREIGN KEY (`created_by_user_id`) REFERENCES `users`(`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告版本快照表';

CREATE TABLE IF NOT EXISTS `report_schedules` (
    `id`                     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '定时配置主键',
    `report_id`              BIGINT       NOT NULL COMMENT '报告 ID',
    `enabled`                TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否启用',
    `cron_expression`        VARCHAR(100) NOT NULL COMMENT 'Spring cron 表达式',
    `last_run_at`            DATETIME     DEFAULT NULL COMMENT '最后执行时间',
    `next_run_at`            DATETIME     DEFAULT NULL COMMENT '下次执行时间',
    `notification_channels`  JSON         COMMENT '通知渠道: ["email","slack","wechat_work"]',
    `notification_targets`   JSON         COMMENT '邮箱/webhook URL 列表',
    `created_at`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_schedules_report_id` (`report_id`),
    CONSTRAINT `fk_report_schedules_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告定时生成配置表';

CREATE TABLE IF NOT EXISTS `report_templates` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '模板主键',
    `code`            VARCHAR(50)  NOT NULL COMMENT '模板编码',
    `name`            VARCHAR(100) NOT NULL COMMENT '模板名称',
    `description`     TEXT         COMMENT '模板描述',
    `page_count`      INT          NOT NULL DEFAULT 1 COMMENT '页数',
    `default_blocks`  JSON         NOT NULL COMMENT '默认 blocks',
    `thumbnail_url`   VARCHAR(500) DEFAULT NULL COMMENT '缩略图 URL',
    `is_premium`      TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '是否付费模板',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_templates_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告模板表';
```

- [ ] **Step 2: 追加三套内置模板种子**

接在四张表之后：

```sql
INSERT IGNORE INTO `report_templates`
    (`code`, `name`, `description`, `page_count`, `default_blocks`, `thumbnail_url`, `is_premium`)
VALUES
('full_analysis', '完整市场分析', '覆盖市场评分、趋势、画像、痛点与机会的完整报告', 12,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":""},"data":{}},{"id":"score","type":"score","order":1,"config":{},"data":{}},{"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"30d","chartType":"line"},"data":{}},{"id":"bar","type":"bar_chart","order":3,"config":{"metrics":["search"]},"data":{}},{"id":"pie","type":"pie_chart","order":4,"config":{"metric":"social"},"data":{}},{"id":"radar","type":"radar","order":5,"config":{},"data":{}},{"id":"persona","type":"persona","order":6,"config":{},"data":{}},{"id":"pain","type":"pain_points","order":7,"config":{},"data":{}},{"id":"opportunity","type":"opportunity_grid","order":8,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":9,"config":{"content":"","autoRefresh":false},"data":{}},{"id":"text","type":"rich_text","order":10,"config":{"html":""},"data":{}}]',
 NULL, 0),
('investor_brief', '投资人简报', '面向投资人的精简市场简报', 4,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":"投资简报"},"data":{}},{"id":"score","type":"score","order":1,"config":{},"data":{}},{"id":"trend","type":"trend_chart","order":2,"config":{"metrics":["search","social"],"timeRange":"90d","chartType":"line"},"data":{}},{"id":"opportunity","type":"opportunity_grid","order":3,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}]',
 NULL, 1),
('competitor_quickview', '竞品速览', '竞品格局与差异点速览', 3,
 '[{"id":"cover","type":"cover","order":0,"config":{"subtitle":"竞品速览"},"data":{}},{"id":"bar","type":"bar_chart","order":1,"config":{"metrics":["social"]},"data":{}},{"id":"radar","type":"radar","order":2,"config":{},"data":{}},{"id":"table","type":"table","order":3,"config":{},"data":{}},{"id":"insight","type":"ai_insight","order":4,"config":{"content":"","autoRefresh":false},"data":{}}]',
 NULL, 0);
```

- [ ] **Step 3: 创建已有数据库的迁移脚本**

新建 `backend/src/main/resources/db/migrations/2026-12-03-report-system.sql`：文件头写中文说明（四张表 + 种子、幂等、生产需手动执行）和 `SET NAMES utf8mb4;`，正文原样复制 Step 1 的四条 `CREATE TABLE IF NOT EXISTS` 和 Step 2 的 `INSERT IGNORE`。不要写 `USE` 语句。

- [ ] **Step 4: 创建四个实体**

- `Report`：`@TableName("reports")`，字段 `Long id`（`@TableId(type = IdType.AUTO)`）、`Long userId`、`Long projectId`、`String title`、`String templateCode`、`String description`、`String coverConfig`、`String blocks`、`String settings`、`String status`、`String shareToken`、`String sharePassword`、`String sharePermission`、`Integer version`、`LocalDateTime createdAt`、`LocalDateTime updatedAt`；类上 `@Data @Builder @NoArgsConstructor @AllArgsConstructor`。
- `ReportVersion`：`@TableName("report_versions")`，字段 `id`、`Long reportId`、`Integer version`、`String blocks`、`String changedBy`、`String changeDescription`、`Long createdByUserId`、`LocalDateTime createdAt`。
- `ReportSchedule`：`@TableName("report_schedules")`，字段 `id`、`Long reportId`、`Boolean enabled`、`String cronExpression`、`LocalDateTime lastRunAt`、`LocalDateTime nextRunAt`、`String notificationChannels`、`String notificationTargets`、`LocalDateTime createdAt`、`LocalDateTime updatedAt`。
- `ReportTemplate`：`@TableName("report_templates")`，字段 `id`、`String code`、`String name`、`String description`、`Integer pageCount`、`String defaultBlocks`、`String thumbnailUrl`、`Boolean isPremium`、`LocalDateTime createdAt`、`LocalDateTime updatedAt`；`isPremium` 上加 `@TableField("is_premium")`。

四个实体都不需要 `autoResultMap`（JSON 列是 `String`）。

- [ ] **Step 5: 创建四个 Mapper**

每个文件都是 `@Mapper public interface XxxMapper extends BaseMapper<Xxx> {}`，与 `ProjectMapper` 一致。

- [ ] **Step 6: 增加 7xxx 错误码**

在 `ResultCode` 的数据源段之后追加：

```java
// 报告模块 7xxx
REPORT_NOT_FOUND(7001, "报告不存在"),
REPORT_FORBIDDEN(7002, "无权操作该报告"),
REPORT_TEMPLATE_NOT_FOUND(7003, "报告模板不存在"),
REPORT_TEMPLATE_CODE_EXISTS(7004, "模板编码已存在"),
REPORT_TEMPLATE_BUILTIN_DELETE(7005, "内置模板不可删除"),
REPORT_TEMPLATE_IN_USE(7006, "模板仍被报告使用，无法删除"),
REPORT_BLOCK_INVALID(7007, "报告内容块不合法");
```

- [ ] **Step 7: 编译验证**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: BUILD SUCCESS。

- [ ] **Step 8: 提交**

```bash
git add backend/src/main/resources/db/init.sql \
        backend/src/main/resources/db/migrations/2026-12-03-report-system.sql \
        backend/src/main/java/com/marketai/backend/entity/Report.java \
        backend/src/main/java/com/marketai/backend/entity/ReportVersion.java \
        backend/src/main/java/com/marketai/backend/entity/ReportSchedule.java \
        backend/src/main/java/com/marketai/backend/entity/ReportTemplate.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportVersionMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportScheduleMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportTemplateMapper.java \
        backend/src/main/java/com/marketai/backend/common/ResultCode.java
git commit -m "feat(report): 增加报告系统数据模型与持久层" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: blocks / 封面 / 设置校验器

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/report/ReportBlock.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/report/CoverConfig.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/report/ReportSettings.java`
- Create: `backend/src/main/java/com/marketai/backend/service/report/ReportBlockValidator.java`
- Test: `backend/src/test/java/com/marketai/backend/service/report/ReportBlockValidatorTest.java`

**Interfaces:**
- Consumes: `ResultCode.REPORT_BLOCK_INVALID`、`ResultCode.PARAM_ERROR`、`BusinessException`。
- Produces（Task 3/4/5 使用）：
  - `List<ReportBlock> validateBlocks(List<ReportBlock> blocks)`
  - `CoverConfig validateCoverConfig(CoverConfig coverConfig)`
  - `ReportSettings validateSettings(ReportSettings settings)`
  - `List<ReportBlock> parseBlocks(String json)`
  - `String writeBlocks(List<ReportBlock> blocks)`
  - `String writeCoverConfig(CoverConfig coverConfig)`
  - `String writeSettings(ReportSettings settings)`
  - `CoverConfig readCoverConfig(String json)`
  - `ReportSettings readSettings(String json)`

- [ ] **Step 1: 创建三个 DTO**

```java
// ReportBlock
@Data @Builder @NoArgsConstructor @AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReportBlock {
    private String id;
    private String type;
    private Integer order;
    private Map<String, Object> config;
    private Map<String, Object> data;
}
```

```java
// CoverConfig
@Data
public class CoverConfig {
    @Size(max = 200, message = "封面副标题最长200个字符")
    private String subtitle;
    @Size(max = 500, message = "品牌 Logo URL 最长500个字符")
    private String brandLogo;
    @Pattern(regexp = "^$|^#[0-9A-Fa-f]{6}$", message = "brandColor 必须为 #RRGGBB")
    private String brandColor;
}
```

```java
// ReportSettings
@Data
public class ReportSettings {
    private Boolean showDataSources;
    private Boolean showCharts;
    private Boolean showLogo;
}
```

- [ ] **Step 2: 写失败测试 `ReportBlockValidatorTest`**

构造方式：`new ReportBlockValidator(new ObjectMapper())`。至少覆盖：

```java
@Test
void shouldRejectDuplicateId() {
    ReportBlock a = block("cover", "cover", 0);
    ReportBlock b = block("cover", "rich_text", 1);
    assertThatThrownBy(() -> validator.validateBlocks(List.of(a, b)))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7007);
}

@Test
void shouldRejectOversizedJson() {
    ReportBlock b = block("text", "rich_text", 0);
    b.setConfig(Map.of("html", "x".repeat(1_100_000)));
    assertThatThrownBy(() -> validator.validateBlocks(List.of(b)))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7007);
}

@Test
void shouldRejectMalformedJson() {
    assertThatThrownBy(() -> validator.parseBlocks("{not-json"))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7007);
}

@Test
void shouldFillMissingSettingsWithTrue() {
    ReportSettings input = new ReportSettings();
    input.setShowLogo(false);
    ReportSettings out = validator.validateSettings(input);
    assertThat(out.getShowDataSources()).isTrue();
    assertThat(out.getShowCharts()).isTrue();
    assertThat(out.getShowLogo()).isFalse();
}
```

同文件补充这些测试方法（断言均为 `BusinessException` code）：
- `shouldNormalizeNullConfigAndData`：`config`/`data` 为 null → 返回 `{}`。
- `shouldRejectUnknownType`：type `unknown` → 7007。
- `shouldRejectDuplicateOrder`：两个 order=0 → 7007。
- `shouldRejectNegativeOrder`：order=-1 → 7007。
- `shouldRejectBlankId`：id `" "` → 7007。
- `shouldRejectMoreThan200Blocks`：201 个 id 唯一、order 0..200 的块 → 7007。
- `shouldRejectInvalidBrandColor`：`brandColor="red"` → code 400。
- `shouldRoundTripBlocks`：`writeBlocks` 后再 `parseBlocks`，id/type/order/config 不变。
- `shouldDefaultNullBlocksToEmptyList`：`validateBlocks(null)` 返回空列表。

- [ ] **Step 3: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportBlockValidatorTest`
Expected: 编译失败（`ReportBlockValidator` 不存在）。

- [ ] **Step 4: 实现 `ReportBlockValidator`**

`@Component`，显式构造器 `public ReportBlockValidator(ObjectMapper objectMapper)`。常量：

```java
private static final int MAX_BLOCKS = 200;
private static final int MAX_BLOCKS_BYTES = 1_048_576;
private static final Set<String> ALLOWED_TYPES = Set.of(
        "cover", "score", "trend_chart", "bar_chart", "pie_chart", "radar",
        "table", "persona", "pain_points", "opportunity_grid",
        "ai_insight", "rich_text", "page_break");
```

行为：

- `validateBlocks(null)` → `new ArrayList<>()`；非 null 先复制列表。
- 数量 >200 → `blockInvalid("内容块数量不能超过200个")`。
- 每块按顺序校验：id trim 后非空且 ≤64；type 在集合内；order 非 null 且 ≥0；id/order 用 `HashSet` 查重；`config`/`data` 为 null 时置 `new LinkedHashMap<>()`。
- 全部通过后用 `objectMapper.writeValueAsBytes(list).length` 检查 ≤1 MiB，超限 → 7007。
- `parseBlocks(null/blank)` → 空列表；解析异常 → 7007；解析结果再走 `validateBlocks`。
- `writeBlocks` = `validateBlocks` 后序列化；序列化异常 → 7007。
- `validateCoverConfig(null)` → `new CoverConfig()`；非 null 时：`subtitle` >200、`brandLogo` >500、`brandColor` 不匹配 `^#[0-9A-Fa-f]{6}$` → `BusinessException(ResultCode.PARAM_ERROR, "…")`；空白字符串归一化为 null。
- `validateSettings(null)` → 三个字段都 true；非 null 时缺失字段补 true，返回新对象。
- `writeCoverConfig`：先 validate；三个字段都为 null 时返回 `"{}"`，否则序列化。`writeSettings`：先 validate 再序列化（始终包含三个布尔值）。`readCoverConfig` / `readSettings` 对 null/blank 返回默认对象，解析失败抛 7007。
- 错误消息要能定位：如 `"第 2 个内容块缺少 id"`、`"内容块 id 重复: cover"`。

- [ ] **Step 5: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=ReportBlockValidatorTest`
Expected: 全部 PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/report \
        backend/src/main/java/com/marketai/backend/service/report \
        backend/src/test/java/com/marketai/backend/service/report
git commit -m "feat(report): 增加 blocks 与封面设置校验器" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: 模板服务与接口

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/report/CreateReportTemplateRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/report/UpdateReportTemplateRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/report/ReportTemplateVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/ReportTemplateService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/ReportTemplateServiceImpl.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/ReportTemplateController.java`
- Test: `backend/src/test/java/com/marketai/backend/service/impl/ReportTemplateServiceImplTest.java`
- Test: `backend/src/test/java/com/marketai/backend/controller/ReportTemplateControllerTest.java`

**Interfaces:**
- Consumes: Task 1 的 `ReportTemplateMapper`、`ReportMapper`、`ReportTemplate`；Task 2 的 `ReportBlockValidator`。
- Produces（Task 4 使用）：`ReportTemplateService` 的读方法；Service 构造器 `ReportTemplateServiceImpl(ReportMapper reportMapper, ReportBlockValidator validator)`（`baseMapper` 由 `ServiceImpl` 注入）。

- [ ] **Step 1: 写失败的 Service 测试**

`ReportTemplateServiceImplTest` 使用 `@ExtendWith(MockitoExtension.class)`；`@Mock ReportTemplateMapper templateMapper`、`@Mock ReportMapper reportMapper`、`@Spy ReportBlockValidator validator = new ReportBlockValidator(new ObjectMapper())`、`@InjectMocks ReportTemplateServiceImpl service`；`@BeforeEach` 用 `ReflectionTestUtils.setField(service, "baseMapper", templateMapper)`。

关键用例：

```java
@Test
void shouldRejectDuplicateCode() {
    when(templateMapper.selectCount(any())).thenReturn(1L);
    CreateReportTemplateRequest req = createRequest("full_analysis");
    assertThatThrownBy(() -> service.createTemplate(req))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7004);
    verify(templateMapper, never()).insert(any());
}

@Test
void shouldRejectDeletingBuiltinTemplate() {
    when(templateMapper.selectById(1L)).thenReturn(template(1L, "full_analysis"));
    assertThatThrownBy(() -> service.deleteTemplate(1L))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7005);
    verify(templateMapper, never()).deleteById(anyLong());
}

@Test
void shouldRejectDeletingTemplateInUse() {
    when(templateMapper.selectById(2L)).thenReturn(template(2L, "weekly_digest"));
    when(reportMapper.selectCount(any())).thenReturn(1L);
    assertThatThrownBy(() -> service.deleteTemplate(2L))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 7006);
}

@Test
void shouldDeleteUnusedCustomTemplate() {
    when(templateMapper.selectById(2L)).thenReturn(template(2L, "weekly_digest"));
    when(reportMapper.selectCount(any())).thenReturn(0L);
    when(templateMapper.deleteById(2L)).thenReturn(1);
    service.deleteTemplate(2L);
    verify(templateMapper).deleteById(2L);
}
```

补充用例：
- `shouldCreateCustomTemplate`：selectCount=0，insert=1，返回 code/name，`pageCount` 缺省为 1、`isPremium` 缺省 false。
- `shouldRejectMissingTemplateOnGet` → 7003。
- `shouldUpdateWithoutChangingCode`：更新请求不含 code，`updateById` 捕获的实体 code 仍为原值。
- `shouldRejectInvalidDefaultBlocks`：validator 抛 7007 时 `insert` 不被调用。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportTemplateServiceImplTest`
Expected: 编译失败（Service 不存在）。

- [ ] **Step 3: 实现 DTO / VO / Service**

`CreateReportTemplateRequest`：

```java
@NotBlank(message = "模板编码不能为空")
@Pattern(regexp = "^[a-z][a-z0-9_]{1,49}$", message = "模板编码只能是小写字母、数字和下划线，2-50位")
private String code;
@NotBlank @Size(max = 100) private String name;
private String description;
@Min(1) @Max(1000) private Integer pageCount;
@NotNull(message = "默认内容块不能为空") private List<ReportBlock> defaultBlocks;
@Size(max = 500) private String thumbnailUrl;
private Boolean isPremium;
```

`UpdateReportTemplateRequest`：同样的字段但去掉 `code`，`name` 用 `@Size(min = 1, max = 100)`，其余可空。

`ReportTemplateVO`：`id, code, name, description, pageCount, List<ReportBlock> defaultBlocks, thumbnailUrl, isPremium, createdAt, updatedAt`。

`ReportTemplateService` 接口：

```java
List<ReportTemplateVO> listTemplates();
ReportTemplateVO getTemplate(Long id);
ReportTemplateVO createTemplate(CreateReportTemplateRequest request);
ReportTemplateVO updateTemplate(Long id, UpdateReportTemplateRequest request);
void deleteTemplate(Long id);
```

`ReportTemplateServiceImpl extends ServiceImpl<ReportTemplateMapper, ReportTemplate>`，Lombok `@RequiredArgsConstructor`，字段 `private final ReportMapper reportMapper; private final ReportBlockValidator validator;`。

行为：

- `listTemplates`：按 id 升序，映射 VO（`parseBlocks(defaultBlocks)`）。
- `getTemplate`：不存在 → 7003。
- `createTemplate`：`count(eq code)>0` → 7004；`validator.validateBlocks(defaultBlocks)`；`pageCount` 默认 1，`isPremium` 默认 false；`insert` 后返回 VO。
- `updateTemplate`：先取实体；`name` 非 null 时不能是空白；`defaultBlocks` 非 null 时校验；`pageCount`、`thumbnailUrl`、`description`、`isPremium` 非 null 才更新；`code` 永不修改；`updateById` 后重新 `getById` 返回。
- `deleteTemplate`：取实体；code 属于内置集合 → 7005；`reportMapper.selectCount(eq Report::getTemplateCode, code) > 0` → 7006；`deleteById`。
- 内置集合常量：`Set.of("full_analysis", "investor_brief", "competitor_quickview")`。

- [ ] **Step 4: 实现 Controller 与管理权限测试**

`ReportTemplateController`：`@RestController @RequestMapping("/api/v1/report-templates")`，注入 `ReportTemplateService`、`AdminChecker`。

- `GET /`、`GET /{id}`：`checkAuth(user)` 后调用 service。
- `POST /`、`PUT /{id}`、`DELETE /{id}`：先 `checkAuth`，再 `adminChecker.isAdmin(user)`，false 抛 `BusinessException(ResultCode.FORBIDDEN)`。

`ReportTemplateControllerTest` 直接调用 Controller 方法（不启动 MockMvc）：

```java
@Test
void shouldRejectNonAdminTemplateWrite() {
    User user = User.builder().id(1L).email("user@example.com").build();
    when(adminChecker.isAdmin(user)).thenReturn(false);
    assertThatThrownBy(() -> controller.create(user, req))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 403);
    verifyNoInteractions(service);
}

@Test
void shouldAllowAdminTemplateWrite() {
    User user = User.builder().id(1L).email("admin@example.com").build();
    when(adminChecker.isAdmin(user)).thenReturn(true);
    when(service.createTemplate(req)).thenReturn(vo);
    controller.create(user, req);
    verify(service).createTemplate(req);
}

@Test
void shouldRejectAnonymousRead() {
    assertThatThrownBy(() -> controller.list(null))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 401);
}
```

- [ ] **Step 5: 运行测试**

Run: `cd backend && mvn test -Dtest=ReportTemplateServiceImplTest,ReportTemplateControllerTest`
Expected: 全部 PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/report \
        backend/src/main/java/com/marketai/backend/vo/report \
        backend/src/main/java/com/marketai/backend/service/ReportTemplateService.java \
        backend/src/main/java/com/marketai/backend/service/impl/ReportTemplateServiceImpl.java \
        backend/src/main/java/com/marketai/backend/controller/ReportTemplateController.java \
        backend/src/test/java/com/marketai/backend/service/impl/ReportTemplateServiceImplTest.java \
        backend/src/test/java/com/marketai/backend/controller/ReportTemplateControllerTest.java
git commit -m "feat(report): 增加报告模板服务与管理接口" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: 报告 Service（CRUD + 归属校验 + 版本自增）

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/report/CreateReportRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/report/UpdateReportRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/report/ReportVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/report/ReportSummaryVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/ReportService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java`
- Test: `backend/src/test/java/com/marketai/backend/service/impl/ReportServiceImplTest.java`

**Interfaces:**
- Consumes: Task 1 的 `Report`、`ReportMapper`、`ProjectMapper`、`ReportTemplateMapper`、`ReportTemplate`；Task 2 的 `ReportBlock`、`CoverConfig`、`ReportSettings`、`ReportBlockValidator`；Task 3 的模板读取不直接依赖 Service，直接用 `ReportTemplateMapper`。
- Produces（Task 5 使用）：
  - `ReportVO create(Long userId, CreateReportRequest request)`
  - `Page<ReportSummaryVO> list(Long userId, int page, int size, Long projectId, String status, String keyword, String templateCode)`
  - `ReportVO getDetail(Long userId, Long reportId)`
  - `ReportVO update(Long userId, Long reportId, UpdateReportRequest request)`
  - `void archive(Long userId, Long reportId)`

- [ ] **Step 1: 写失败的 Service 测试**

构造：`service = new ReportServiceImpl(projectMapper, templateMapper, validator);` 再 `ReflectionTestUtils.setField(service, "baseMapper", reportMapper)`。`validator` 用真实 `new ReportBlockValidator(new ObjectMapper())`。

列表测试统一 stub：`when(reportMapper.selectPage(any(Page.class), any())).thenAnswer(inv -> inv.getArgument(0));`，否则 `ServiceImpl.page` 会拿到 null。

关键用例：

```java
@Test
void shouldCreateFromTemplateWhenBlocksOmitted() {
    when(projectMapper.selectById(100L)).thenReturn(project(100L, USER_ID));
    when(templateMapper.selectOne(any())).thenReturn(templateWithBlocks("full_analysis"));
    when(reportMapper.insert(any())).thenReturn(1);

    CreateReportRequest req = new CreateReportRequest();
    req.setProjectId(100L);
    req.setTitle("测试报告");
    req.setTemplateCode("full_analysis");

    ReportVO vo = service.create(USER_ID, req);

    assertThat(vo.getBlocks()).hasSize(1);
    ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
    verify(reportMapper).insert(captor.capture());
    assertThat(captor.getValue().getVersion()).isEqualTo(1);
    assertThat(captor.getValue().getBlocks()).contains("\"cover\"");
}

@Test
void shouldNotCopyTemplateWhenBlocksExplicitlyEmpty() {
    when(projectMapper.selectById(100L)).thenReturn(project(100L, USER_ID));
    when(templateMapper.selectOne(any())).thenReturn(templateWithBlocks("full_analysis"));
    when(reportMapper.insert(any())).thenReturn(1);

    CreateReportRequest req = new CreateReportRequest();
    req.setProjectId(100L);
    req.setTitle("测试报告");
    req.setTemplateCode("full_analysis");
    req.setBlocks(List.of());

    service.create(USER_ID, req);

    ArgumentCaptor<Report> captor = ArgumentCaptor.forClass(Report.class);
    verify(reportMapper).insert(captor.capture());
    assertThat(captor.getValue().getBlocks()).isEqualTo("[]");
}

@Test
void shouldRejectProjectOwnedByAnotherUser() {
    when(projectMapper.selectById(100L)).thenReturn(project(100L, 999L));
    CreateReportRequest req = new CreateReportRequest();
    req.setProjectId(100L);
    req.setTitle("测试报告");
    assertThatThrownBy(() -> service.create(USER_ID, req))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 2002);
}

@Test
void shouldIncrementVersionAndClearTemplateCode() {
    Report existing = report(1L, USER_ID, 3);
    existing.setTemplateCode("full_analysis");
    when(reportMapper.selectById(1L)).thenReturn(existing);
    when(reportMapper.updateById(any())).thenReturn(1);

    UpdateReportRequest req = new UpdateReportRequest();
    req.setTemplateCode("");
    service.update(USER_ID, 1L, req);

    assertThat(existing.getTemplateCode()).isNull();
    assertThat(existing.getVersion()).isEqualTo(4);
}
```

补充用例：
- `shouldRejectMissingProject` → 2001。
- `shouldRejectUnknownTemplateCode` → 7003。
- `shouldRejectMissingReportOnDetail` → 7001；`shouldRejectDetailForAnotherUser` → 7002。
- `shouldRejectBlankTitleOnUpdate` → 400（title 为 `"  "`）。
- `shouldArchiveWithoutChangingVersion`：status draft、version 3 → archived 且 version 仍 3。
- `shouldArchiveIdempotently`：已是 archived 时不再 `updateById`。
- `shouldExcludeArchivedByDefault`：调用 `list(USER_ID, 1, 12, null, null, null, null)`，捕获传给 `selectPage` 的 `LambdaQueryWrapper`，断言 SQL 片段包含 `status` 且包含 `<>`。
- `shouldFilterByStatusWhenProvided`：status=published 时 SQL 片段包含 `status =`。
- `shouldCapListSizeAt100`：传入 size=500，捕获 `Page` 的 size 为 100。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportServiceImplTest`
Expected: 编译失败（Service 不存在）。

- [ ] **Step 3: 实现 DTO / VO / Service**

`CreateReportRequest`：

```java
@NotNull(message = "项目 ID 不能为空") private Long projectId;
@NotBlank @Size(max = 200) private String title;
@Size(max = 50) private String templateCode;
private String description;
@Valid private CoverConfig coverConfig;
private List<ReportBlock> blocks;
@Valid private ReportSettings settings;
@Pattern(regexp = "draft|published|archived", message = "报告状态只能是 draft/published/archived")
private String status;
```

`UpdateReportRequest`：不包含 `projectId`；`title` 用 `@Size(min = 1, max = 200)`；其余同上，全部可空。

`ReportVO`：`id, userId, projectId, title, templateCode, description, CoverConfig coverConfig, List<ReportBlock> blocks, ReportSettings settings, status, shareToken, sharePermission, Boolean hasSharePassword, version, createdAt, updatedAt`。

`ReportSummaryVO`：`id, userId, projectId, title, description, templateCode, status, version, createdAt, updatedAt`。

`ReportService` 接口签名见 Interfaces。

`ReportServiceImpl extends ServiceImpl<ReportMapper, Report>`，`@RequiredArgsConstructor`，字段 `private final ProjectMapper projectMapper; private final ReportTemplateMapper reportTemplateMapper; private final ReportBlockValidator blockValidator;`。

创建流程：

1. `projectMapper.selectById`：null → 2001；`userId` 不等 → 2002。
2. `templateCode` 非空时查 `ReportTemplate`：null → 7003。
3. blocks 解析：request.blocks 为 null 且有模板 → `blockValidator.parseBlocks(template.getDefaultBlocks())`；否则 `blockValidator.validateBlocks(request.blocks)`（null → 空列表）。
4. cover/settings 校验并序列化；`status` 空则 `draft`；`templateCode` 空白则 null。
5. `Report.builder()...userId(userId).version(1).sharePermission("view")`，`baseMapper.insert`，返回 `toVO(report)`（创建响应不重新查库，时间字段可能为 null，与 ProjectService 现有行为一致）。

列表流程：

- `page < 1` 归 1；`size` 夹在 1–100。
- wrapper：`eq(Report::getUserId, userId)`；`projectId` 非 null 时 eq；`templateCode` 非空时 eq；`status` 非空时 eq，否则 `ne(Report::getStatus, "archived")`；`keyword` 非空时 `and(w -> w.like(title).or().like(description))`；`orderByDesc(updatedAt)`。
- `Page<Report> pageResult = page(new Page<>(page, size), wrapper);` 映射为 `Page<ReportSummaryVO>`，保留 total/current/size/pages。

详情流程：`selectById` → null 7001；`userId` 不等 7002；`toVO`。

更新流程：

1. 取报告并校验归属。
2. `title` 非 null：trim 后为空 → `BusinessException(PARAM_ERROR, "报告标题不能为空")`，否则 set。
3. `description` 非 null：空白 → null，否则 set。
4. `templateCode` 非 null：空白 → null；否则查询存在性，不存在 → 7003；set。
5. `coverConfig` 非 null：validate + write；`settings` 非 null：validate + write；`blocks` 非 null：validate + write。
6. `status` 非 null：set。
7. `version = version + 1`；`updateById`；返回 `toVO(getById(reportId))`。

归档：取报告并校验归属；已是 archived 直接 return；否则 set archived 后 `updateById`，不改 version。

`toVO`：`blockValidator.parseBlocks`、`readCoverConfig`、`readSettings`；`hasSharePassword = sharePassword != null`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=ReportServiceImplTest`
Expected: 全部 PASS。

- [ ] **Step 5: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/report \
        backend/src/main/java/com/marketai/backend/vo/report \
        backend/src/main/java/com/marketai/backend/service/ReportService.java \
        backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java \
        backend/src/test/java/com/marketai/backend/service/impl/ReportServiceImplTest.java
git commit -m "feat(report): 增加报告 CRUD 服务" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: 报告接口

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/controller/ReportController.java`
- Test: `backend/src/test/java/com/marketai/backend/controller/ReportControllerTest.java`

**Interfaces:**
- Consumes: Task 4 的 `ReportService` 五个方法、`ReportVO`、`ReportSummaryVO`。
- Produces: `/api/v1/reports` 的 5 个 HTTP 接口。

- [ ] **Step 1: 写失败的 Controller 测试**

`ReportControllerTest`：`@Mock ReportService service`、`@InjectMocks ReportController controller`。

```java
@Test
void shouldRejectAnonymousCreate() {
    assertThatThrownBy(() -> controller.create(null, new CreateReportRequest()))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", 401);
    verifyNoInteractions(service);
}

@Test
void shouldDelegateCreateWithCurrentUser() {
    User user = User.builder().id(7L).email("u@example.com").build();
    CreateReportRequest req = new CreateReportRequest();
    ReportVO vo = ReportVO.builder().id(1L).build();
    when(service.create(7L, req)).thenReturn(vo);
    assertThat(controller.create(user, req).getData()).isSameAs(vo);
    verify(service).create(7L, req);
}

@Test
void shouldDelegateArchive() {
    User user = User.builder().id(7L).email("u@example.com").build();
    controller.delete(user, 1L);
    verify(service).archive(7L, 1L);
}
```

补充：`shouldMapPageToListResponse`——mock `service.list` 返回 `Page`，断言返回 Map 的 `records/total/page/size/pages`。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportControllerTest`
Expected: 编译失败（Controller 不存在）。

- [ ] **Step 3: 实现 `ReportController`**

```java
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@Tag(name = "报告", description = "报告 CRUD")
public class ReportController {
    private final ReportService reportService;

    @PostMapping
    public Result<ReportVO> create(@AuthenticationPrincipal User user,
                                   @Valid @RequestBody CreateReportRequest request) { ... }

    @GetMapping
    public Result<Map<String, Object>> list(@AuthenticationPrincipal User user,
                                            @RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "12") int size,
                                            @RequestParam(required = false) Long projectId,
                                            @RequestParam(required = false) String status,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String templateCode) { ... }

    @GetMapping("/{id}")
    public Result<ReportVO> detail(@AuthenticationPrincipal User user, @PathVariable Long id) { ... }

    @PutMapping("/{id}")
    public Result<ReportVO> update(@AuthenticationPrincipal User user, @PathVariable Long id,
                                   @Valid @RequestBody UpdateReportRequest request) { ... }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@AuthenticationPrincipal User user, @PathVariable Long id) { ... }
}
```

- 每个方法先 `checkAuth(user)`（null → `ResultCode.UNAUTHORIZED`）。
- `list` 返回 `Map.of("records", result.getRecords(), "total", result.getTotal(), "page", result.getCurrent(), "size", result.getSize(), "pages", result.getPages())`。
- `delete` 调 `archive`，返回 `Result.success()`。

- [ ] **Step 4: 运行测试**

Run: `cd backend && mvn test -Dtest=ReportControllerTest`
Expected: 全部 PASS。

- [ ] **Step 5: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/controller/ReportController.java \
        backend/src/test/java/com/marketai/backend/controller/ReportControllerTest.java
git commit -m "feat(report): 增加报告 CRUD 接口" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: 文档与全量验证

**Files:**
- Modify: `docs/02-database-schema.md`
- Modify: `docs/03-api-design.md`
- Modify: `CLAUDE.md`
- Add: `docs/superpowers/specs/2026-12-03-report-system-design.md`
- Add: `docs/superpowers/plans/2026-12-03-report-system.md`

**Interfaces:**
- Consumes: Task 1–5 的最终实现。
- Produces: 与代码一致的数据库/API/项目约定文档。

- [ ] **Step 1: 更新 `docs/02-database-schema.md`**

- ER 图增加 `users ||--o{ reports`、`projects ||--o{ reports`、`reports ||--o{ report_versions`、`reports ||--o{ report_schedules`。
- 增加四张表的字段清单（与 Task 1 的 DDL 一致），标注 `report_templates` 是系统级模板、版本/定时/分享为预留能力。

- [ ] **Step 2: 更新 `docs/03-api-design.md`**

增加“报告与模板”章节，列出 5 个报告接口和 5 个模板接口，注明：

- 成功 `code=0`；错误码 7001–7007。
- 报告接口按当前用户隔离；模板写接口仅管理员。
- 更新语义：空字符串清空 `templateCode`/`description`，`[]` 清空 blocks，`projectId` 不可改。
- `share_password` 永不返回；版本/定时/分享接口尚未实现。

- [ ] **Step 3: 更新 `CLAUDE.md`**

在数据源章节后增加“报告模块（Phase 3）”：

- 四张表的职责；`blocks`/`cover_config`/`settings`/`default_blocks` 以 JSON 字符串存储，统一走 `ReportBlockValidator`。
- blocks 限制 200 个/1 MiB/13 种 type；不校验各 type 的 config 内部结构。
- 报告按 `user_id` 隔离；删除是归档；`version` 每次 PUT +1，归档不变，无乐观锁。
- 模板全局可读、管理员可写；内置模板可改不可删；被引用不可删。
- 版本/定时/分享仅建表，尚无接口。
- 已有库需手动执行 `db/migrations/2026-12-03-report-system.sql`。

- [ ] **Step 4: 全量验证**

Run: `cd backend && mvn test`
Expected: 现有 234 个测试 + 新增测试全部通过，0 failures/0 errors。

Run: `cd backend && mvn -q -DskipTests compile`
Expected: BUILD SUCCESS。

- [ ] **Step 5: 检查未提交文件**

Run: `cd /d/code/java/MarketAI && git status --porcelain`
Expected: 只应出现文档/代码改动；不得出现 `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/` 被 stage。

- [ ] **Step 6: 提交**

```bash
git add docs/02-database-schema.md docs/03-api-design.md CLAUDE.md \
        docs/superpowers/specs/2026-12-03-report-system-design.md \
        docs/superpowers/plans/2026-12-03-report-system.md
git commit -m "docs(report): 补充报告系统数据模型与接口说明" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

## 自检记录

- **Spec 覆盖**：数据模型 Task 1；blocks 校验 Task 2；模板管理 Task 3；报告 CRUD Task 4；HTTP 接口 Task 5；文档 Task 6。版本/定时/分享按 spec 明确只建表。
- **类型一致性**：Service 返回 `Page<ReportSummaryVO>` 与 Controller 的 `Map` 映射一致；`ReportBlockValidator` 方法名在 Task 2 定义、Task 3/4 消费一致；`ReportVO` 的 `hasSharePassword` 是 Boolean，避免暴露哈希。
- **Review Focus 测试**：更新清空语义（Task 4 `shouldIncrementVersionAndClearTemplateCode`）、跨用户（Task 4 `shouldRejectProjectOwnedByAnotherUser`/`shouldRejectDetailForAnotherUser`）、非法 blocks（Task 2 全部）、模板删除保护（Task 3）、模板复制语义（Task 4 前两个用例）。
