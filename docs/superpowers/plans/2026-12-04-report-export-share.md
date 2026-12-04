# 报告导出与在线分享 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

> **实现后注记（2026-12-04）：** 本计划中的 `REPORT_EXPORT_*` / `SHARE_BASE_URL` 环境变量与“一次性 token”措辞已被实际实现取代——使用 `MARKETAI_*` 环境变量与 7 天可重复下载 token，详见 `docs/05-deployment.md` 与设计 spec。

**Goal:** 为 MarketAI 报告增加 PDF/PPT/Excel 异步导出、只读在线分享、访问日志和公开分享页，导出与分享共用后端真实数据渲染。

**Architecture:** `ReportRenderService` 按报告快照解析真实项目数据；`PdfExporter`/`PptExporter`/`ExcelExporter` 共用 `ReportExporter` 接口；导出任务落 `report_export_tasks`，虚拟线程执行，WebSocket 推进度，一次性 token 下载；`ShareLinkService` 管理 token/BCrypt 密码/访问日志，公开接口只返回 `ShareRenderVO`。

**Tech Stack:** Spring Boot 3.2.3、Java 21、MyBatis-Plus 3.5.5、MySQL 8、Apache POI 5.2.5、OpenHTMLToPDF 1.0.10、Thymeleaf、JFreeChart 1.5.4、Jsoup 1.17.2、Vue 3 + TypeScript、vue-draggable-plus、TipTap。

**Spec:** `docs/superpowers/specs/2026-12-04-report-export-share-design.md`

## Global Constraints

- 导出统一异步：`POST /api/v2/reports/{id}/export` 只返回 `{taskId,status}`；前端 WS + 3 秒轮询兜底；任务状态和 progress 必须落库。
- POST 时快照报告内容（`report_snapshot`），worker 不读最新报告；前端导出前必须 `saveNow()`。
- 分享权限只接受 `view`；`comment`/`edit` 返回 400。分享页只读，不新增评论表或公开写接口。
- 分享 token 32 字节 `SecureRandom` URL-safe；密码 BCrypt，4–64 字符；只对错误密码计数，15 分钟 10 次，超限 envelope `code=429`。
- 未知分享 token 返回 7008，**不写访问日志**；归档报告分享链接返回 7008，归档时清空 shareToken/sharePassword。
- 下载 token 是不可猜的 7 天 bearer URL，可重复下载；文件 7 天后清理。
- 公开放行仅 `/api/v2/share/**` 和 `/api/v2/reports/exports/*/download`；其余保持认证。
- `ReportRenderService` 的 data 必须匹配现有前端 block 契约：persona 有 `age/tags`；pain severity 1–5；opportunity impact/effort 1–5；table 用 `config.columns`。
- 分享页 `useDemoData=false`，子 block 必须透传；空数据显示“暂无数据”，不显示示例分数/画像。
- 中文字体只使用 OFL 授权的 TTF（`NotoSansSC-Regular.ttf`）；缺字体时导出失败，不提交系统字体、不生成乱码。
- 服务端导出跳过远程 Logo URL（SSRF），只接受 data URL；品牌色仍生效。
- 不得 stage `backend/src/main/resources/application.yml` 的本地 Key 改动、`1.md`、`.superpowers/`、`frontend/src/types/*.d.ts`；不 push。
- 提交信息结尾：`Co-Authored-By: Claude Code <noreply@anthropic.com>`。

## Review Focus

1. **数据契约**：resolver 输出的 persona/pain/opportunity/table 形状必须能被现有 block 组件读取；分享页不显示示例数据。测试在 Task 2 + Task 8。
2. **导出快照与异步**：请求时快照、任务状态落库、WS 丢消息后可查询恢复、下载 token 过期/重复下载。测试在 Task 5。
3. **分享安全**：密码 BCrypt、错误尝试限流、未知 token 不落库、归档关闭分享、公开响应不含 userId/哈希。测试在 Task 6。
4. **真实文件输出**：PDF 中文字体嵌入、PPT 含原生图表 part、Excel 可读回概览；文件名中文 URL 编码。测试在 Task 3/4/9。
5. **前端闭环**：导出前保存、WS+poll 自动下载、分享密码流程、公开布局不套 MainLayout。验证在 Task 7/8 的 build + 手工清单。

---

### Task 1: 依赖、表结构、实体与配置

**Files:**
- Modify: `backend/pom.xml`
- Modify: `backend/src/main/resources/application.yml`
- Modify: `backend/src/main/resources/db/init.sql`
- Create: `backend/src/main/resources/db/migrations/2026-12-04-report-export-share.sql`
- Modify: `backend/src/main/java/com/marketai/backend/common/ResultCode.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/ReportExportTask.java`
- Create: `backend/src/main/java/com/marketai/backend/entity/ReportShareAccessLog.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportExportTaskMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/mapper/ReportShareAccessLogMapper.java`
- Create: `backend/src/main/java/com/marketai/backend/config/ReportExportProperties.java`
- Create: `backend/src/main/java/com/marketai/backend/config/ShareLinkProperties.java`

**Interfaces:**
- Produces: 表 `report_export_tasks`、`report_share_access_logs`；实体/Mapper；错误码 7008–7014；配置属性 `ReportExportProperties`、`ShareLinkProperties`。

- [ ] **Step 1: 加 Maven 依赖**

在 `pom.xml` 添加：

```xml
<dependency>
    <groupId>com.openhtmltopdf</groupId>
    <artifactId>openhtmltopdf-pdfbox</artifactId>
    <version>1.0.10</version>
</dependency>
<dependency>
    <groupId>org.thymeleaf</groupId>
    <artifactId>thymeleaf</artifactId>
</dependency>
<dependency>
    <groupId>org.jfree</groupId>
    <artifactId>jfreechart</artifactId>
    <version>1.5.4</version>
</dependency>
<dependency>
    <groupId>org.jsoup</groupId>
    <artifactId>jsoup</artifactId>
    <version>1.17.2</version>
</dependency>
```

POI 5.2.5 已存在，不重复。

- [ ] **Step 2: 追加表到 `db/init.sql`**

```sql
CREATE TABLE IF NOT EXISTS `report_export_tasks` (
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '导出任务主键',
    `user_id`         BIGINT       NOT NULL COMMENT '任务所有者',
    `report_id`       BIGINT       NOT NULL COMMENT '报告 ID',
    `format`          VARCHAR(20)  NOT NULL COMMENT 'pdf/ppt/excel',
    `report_snapshot` JSON         NOT NULL COMMENT '请求时报告快照',
    `options`         JSON         NOT NULL COMMENT '导出选项',
    `status`          VARCHAR(20)  NOT NULL DEFAULT 'pending' COMMENT 'pending/running/completed/failed',
    `progress`        INT          NOT NULL DEFAULT 0 COMMENT '0-100',
    `file_name`       VARCHAR(255) DEFAULT NULL COMMENT '下载文件名',
    `file_path`       VARCHAR(500) DEFAULT NULL COMMENT '服务端路径',
    `file_size`       BIGINT       DEFAULT NULL COMMENT '字节',
    `download_token`  VARCHAR(64)  DEFAULT NULL COMMENT '下载 token',
    `error_message`   TEXT         COMMENT '失败原因',
    `created_at`      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `completed_at`    DATETIME     DEFAULT NULL,
    `expires_at`      DATETIME     DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_report_export_download_token` (`download_token`),
    KEY `idx_report_export_user_created` (`user_id`, `created_at`),
    KEY `idx_report_export_report` (`report_id`),
    KEY `idx_report_export_status` (`status`),
    CONSTRAINT `fk_report_export_user_id` FOREIGN KEY (`user_id`) REFERENCES `users`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_report_export_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告导出任务表';

CREATE TABLE IF NOT EXISTS `report_share_access_logs` (
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志主键',
    `report_id`   BIGINT       NOT NULL COMMENT '报告 ID',
    `share_token` VARCHAR(64)  NOT NULL COMMENT '分享 token',
    `ip`          VARCHAR(45)  DEFAULT NULL COMMENT '访问 IP',
    `user_agent`  VARCHAR(500) DEFAULT NULL COMMENT 'User-Agent',
    `referer`     VARCHAR(500) DEFAULT NULL COMMENT 'Referer',
    `status`      VARCHAR(20)  NOT NULL COMMENT 'success/password_required/password_invalid',
    `created_at`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_share_log_report_created` (`report_id`, `created_at`),
    KEY `idx_share_log_token_created` (`share_token`, `created_at`),
    CONSTRAINT `fk_share_log_report_id` FOREIGN KEY (`report_id`) REFERENCES `reports`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='报告分享访问日志表';
```

- [ ] **Step 3: 创建迁移脚本**

`db/migrations/2026-12-04-report-export-share.sql`：中文头、`SET NAMES utf8mb4;`、上述两条 `CREATE TABLE IF NOT EXISTS`；幂等，无 `USE`。

- [ ] **Step 4: 配置**

在现有 `marketai:` 块内追加（不要新建第二个 `marketai:` 顶层键）：

```yaml
marketai:
  export:
    storage-dir: ${REPORT_EXPORT_DIR:/tmp/marketai-exports}
    retention-days: 7
    font-path: ${REPORT_EXPORT_FONT_PATH:classpath:fonts/NotoSansSC-Regular.ttf}
    font-family: ${REPORT_EXPORT_FONT_FAMILY:Noto Sans SC}
  share:
    base-url: ${SHARE_BASE_URL:http://localhost:5173}
    password-max-attempts: 10
    password-window-minutes: 15
```

`ReportExportProperties`（`@ConfigurationProperties(prefix="marketai.export")`）字段：`String storageDir`、`int retentionDays`、`String fontPath`、`String fontFamily`。`ShareLinkProperties`（prefix `marketai.share`）字段：`String baseUrl`、`int passwordMaxAttempts`、`int passwordWindowMinutes`。两个类加 `@Component`。

- [ ] **Step 5: 实体与 Mapper**

- `ReportExportTask`：`@TableName("report_export_tasks")`，字段 `id,userId,reportId,format,reportSnapshot,options,status,progress,fileName,filePath,fileSize,downloadToken,errorMessage,createdAt,completedAt,expiresAt`；JSON 列 `String`。
- `ReportShareAccessLog`：`@TableName("report_share_access_logs")`，字段 `id,reportId,shareToken,ip,userAgent,referer,status,createdAt`。
- 两个 Mapper 都是 `@Mapper extends BaseMapper<T>`。

- [ ] **Step 6: 错误码**

`ResultCode` 追加：

```java
SHARE_NOT_FOUND(7008, "分享链接不存在或已关闭"),
SHARE_PASSWORD_REQUIRED(7009, "该分享需要密码"),
SHARE_PASSWORD_INVALID(7010, "分享密码错误"),
EXPORT_TASK_NOT_FOUND(7011, "导出任务不存在"),
EXPORT_DOWNLOAD_EXPIRED(7012, "下载链接已过期"),
EXPORT_GENERATION_FAILED(7013, "报告导出失败"),
EXPORT_FORMAT_INVALID(7014, "不支持的导出格式");
```

- [ ] **Step 7: 编译**

Run: `cd backend && mvn -q -DskipTests compile`
Expected: BUILD SUCCESS。

- [ ] **Step 8: 提交**

```bash
git add backend/pom.xml backend/src/main/resources/application.yml \
        backend/src/main/resources/db/init.sql \
        backend/src/main/resources/db/migrations/2026-12-04-report-export-share.sql \
        backend/src/main/java/com/marketai/backend/common/ResultCode.java \
        backend/src/main/java/com/marketai/backend/entity/ReportExportTask.java \
        backend/src/main/java/com/marketai/backend/entity/ReportShareAccessLog.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportExportTaskMapper.java \
        backend/src/main/java/com/marketai/backend/mapper/ReportShareAccessLogMapper.java \
        backend/src/main/java/com/marketai/backend/config/ReportExportProperties.java \
        backend/src/main/java/com/marketai/backend/config/ShareLinkProperties.java
git commit -m "feat(report-export): 增加导出任务与分享访问日志模型" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 2: 报告数据解析与渲染

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/export/ReportSnapshot.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/export/ReportExportOptions.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/export/ReportRenderVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/export/ShareRenderVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportDataResolver.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportRenderService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportExporter.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/ReportDataResolverTest.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/ReportRenderServiceTest.java`

**Interfaces:**
- Consumes: `Report`, `ReportBlock`, `ReportBlockValidator`, `DashboardService`, `InsightReportMapper`, `PersonaMapper`, ObjectMapper。
- Produces: `ReportSnapshot.from(Report, ReportBlockValidator)`；`ReportRenderService.render(ReportSnapshot, ReportExportOptions)`；`ReportRenderService.renderForShare(Report, ReportBlockValidator)`；`ReportExporter` 接口。

- [ ] **Step 1: 写 resolver / render 测试**

`ReportDataResolverTest` 用 Mockito mock `DashboardService`、`InsightReportMapper`、`PersonaMapper`，构造带 blocks 的 snapshot，断言：

- trend_chart：`data.categories == ["2026-01-01"]`，`data.series[0].name == "搜索热度"`，data 为 `[10]`。
- bar_chart：同样时间序列（尊重 metrics/timeRange）。
- pie_chart：`data.series` 来自 top keywords，`name/value` 正确。
- radar：`data.indicators` 至少 3 项，`values` 均在 0–100。
- table：使用 `config.columns` 作为行 key；默认列 `指标/数值/变化`。
- persona：`data.personas[0].age` 是数字、`tags` 是 goals 前 3 项。
- pain_points：`severity` high→5、medium→3、low→1。
- opportunity_grid：`title` 取 name，`impact/effort` 按类型映射。
- 无数据：data 为空数组/空对象，不抛错。
- `showCharts=false`：render 结果不包含图表 block。

`ReportRenderServiceTest`：options 显式值覆盖 settings、未传回退 settings；`showLogo=false` 清空 brandLogo；`renderForShare` permission=view、watermark 正确、不包含编辑字段。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportDataResolverTest`
Expected: 编译失败（类不存在）。

- [ ] **Step 3: 实现 DTO/VO/接口**

`ReportSnapshot`：`reportId,projectId,title,description,coverConfig,settings,blocks,version`；`static ReportSnapshot from(Report, ReportBlockValidator)` 解析 JSON。

`ReportExportOptions`：`Boolean showDataSources, showCharts, showLogo, includeRawAppendix`；`static ReportExportOptions fromSettings(ReportSettings)` 全部默认 true（includeRawAppendix false）。

`ReportRenderVO`：`id,projectId,title,description,CoverConfig coverConfig,ReportSettings settings,List<ReportBlock> blocks,Integer version,LocalDateTime createdAt,LocalDateTime updatedAt`。

`ShareRenderVO`：`id,title,description,coverConfig,settings,blocks,permission,version,createdAt,updatedAt,watermark`。

`ReportExporter`：

```java
public interface ReportExporter {
    String format();
    String extension();
    void export(ReportRenderVO report, ReportExportOptions options,
                Path target, ProgressCallback progress) throws Exception;
    @FunctionalInterface
    interface ProgressCallback { void update(int percent); }
}
```

- [ ] **Step 4: 实现 `ReportDataResolver`**

方法：`void resolve(ReportSnapshot snapshot, List<ReportBlock> blocks)`。逐块 try/catch，单块失败 log WARN、data 留空。

数据查询：

- trend/bar：`dashboardService.getTrend(projectId, timeRange, metrics)`；`timeRange` 缺省 `30d`，`metrics` 从 `config.metrics` 拼逗号。
- pie：`dashboardService.getTopKeywords(projectId, 10)` → `{series:[{name,value}]}`。
- radar：`dashboardService.getMetrics(projectId, timeRange)`；四项计数按最大值为 100 归一化，sentiment 原值；`config.metrics` 至少 3 项时筛选。
- table：top keywords；`config.columns` 是字符串数组，默认 `['指标','数值','变化']`；行 map 按列顺序填 keyword/volume/delta。
- score：`insightReportMapper` 最新 completed（`orderByDesc(completedAt).last("LIMIT 1")`）；`breakdown` 来自 dimensions。
- persona：`personaMapper.selectList(eq projectId)`；`age` 从 `ageRange` 解析首个数字，`tags` 取 goals 前 3。
- pain/opportunity：最新 insight JSON；severity/impact/effort 映射如上。
- ai_insight：`config.content`；rich_text：Jsoup `Safelist.relaxed().removeTags("img","script","style")` 清洗后写回 config.html。
- cover/page_break：无 data。

- [ ] **Step 5: 实现 `ReportRenderService`**

```java
public ReportRenderVO render(ReportSnapshot snapshot, ReportExportOptions options);
public ShareRenderVO renderForShare(Report report, ReportBlockValidator validator);
```

- 合并 options 与 snapshot.settings：options 非 null 覆盖；`includeRawAppendix` 默认 false。
- 复制 blocks（深拷贝），`showCharts=false` 时移除 `trend_chart/bar_chart/pie_chart/radar`；`showLogo=false` 时把 coverConfig.brandLogo 置 null。
- 调 resolver；`ReportRenderVO` 返回。
- `renderForShare` 使用报告 settings 生成 options，permission=view，watermark=`由 MarketAI 生成`。

- [ ] **Step 6: 测试通过**

Run: `cd backend && mvn test -Dtest=ReportDataResolverTest,ReportRenderServiceTest`
Expected: 全部 PASS。

- [ ] **Step 7: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/export \
        backend/src/main/java/com/marketai/backend/vo/export \
        backend/src/main/java/com/marketai/backend/service/export \
        backend/src/test/java/com/marketai/backend/service/export
git commit -m "feat(report-export): 增加报告数据解析与渲染" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 3: 字体、服务端图表与 PDF 导出

**Files:**
- Add: `backend/src/main/resources/fonts/NotoSansSC-Regular.ttf`（OFL，必需资产）
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportFontProvider.java`
- Create: `backend/src/main/java/com/marketai/backend/util/ChartImageGenerator.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/PdfExporter.java`
- Create: `backend/src/main/resources/templates/report/export.html`
- Create: `backend/src/main/java/com/marketai/backend/config/ReportTemplateConfig.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/PdfExporterSampleTest.java`

**Interfaces:**
- Consumes: Task 2 `ReportRenderVO`、`ReportExporter`、`ReportExportOptions`。
- Produces: `ReportFontProvider.fontFile()/awtFont(float)/familyName()`；`ChartImageGenerator.render(ReportBlock, String brandColor)`；`PdfExporter`。

- [ ] **Step 1: 获取字体资产**

把 OFL 授权的 `NotoSansSC-Regular.ttf` 放到 `backend/src/main/resources/fonts/NotoSansSC-Regular.ttf`。如果无法获取该字体，停止并报告 BLOCKED；不要提交微软雅黑/SimHei 等非 OFL 字体。

- [ ] **Step 2: 实现字体提供器**

`ReportFontProvider`：优先 `ClassPathResource(fontPath)`（去掉 `classpath:`），否则读文件路径；缓存 `File`/`Font`/family；缺失抛 `BusinessException(EXPORT_GENERATION_FAILED, "导出字体缺失: " + path)`。为 OpenHTMLToPDF 提供临时文件路径（classpath 时复制到 `java.io.tmpdir`）。

- [ ] **Step 3: 实现 `ChartImageGenerator`**

`byte[] render(ReportBlock block, String brandColor)`：

- 支持 line/bar/pie/radar；800×450；品牌色；中文字体。
- 无 data 返回 null。
- JFreeChart：`ChartFactory.createLineChart/createBarChart/createPieChart`；雷达用 `SpiderWebPlot`。
- 输出 `ChartUtils.writeChartAsPNG`。

- [ ] **Step 4: PDF 模板与导出器**

`templates/report/export.html`：

- `<style>` A4、字体、品牌色、表格/卡片、`.page-break`。
- `th:each` blocks；`th:switch` type：cover/score/trend_chart/bar_chart/pie_chart/radar/table/persona/pain_points/opportunity_grid/ai_insight/rich_text/page_break。
- 图表用 `img src="${block.imageDataUrl}"`；富文本 `th:utext`；表格用 rows/columns。
- `showDataSources` 时追加来源脚注；`showLogo` 且 logo 是 data URL 时显示。
- `page_break` 用 `page-break-before: always`。

`ReportTemplateConfig` 提供 `TemplateEngine`（`ClassLoaderTemplateResolver`，前缀 `templates/`，后缀 `.html`，UTF-8）。

`PdfExporter implements ReportExporter`：

- format `pdf`，extension `pdf`。
- 为每个 chart block 调 `ChartImageGenerator`，base64 写入模板模型。
- `PdfRendererBuilder` + `PDFBoxFontResolver.useFont(fontFile)`；字体族用 `fontFamily`。
- 输出到 `target` 路径；progress 30/60/90/100。

- [ ] **Step 5: 示例 PDF 测试**

`PdfExporterSampleTest` 构造 `ReportRenderVO`（cover + trend_chart + table + rich_text），导出到 `target/export-samples/sample.pdf`：

```java
byte[] pdf = Files.readAllBytes(sample);
assertThat(pdf.length).isGreaterThan(1024);
assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
```

字体缺失时 `Assumptions.assumeTrue(false, "font missing")`，不伪造成功。

Run: `cd backend && mvn test -Dtest=PdfExporterSampleTest`
Expected: PASS（字体存在时）。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/resources/fonts \
        backend/src/main/resources/templates/report/export.html \
        backend/src/main/java/com/marketai/backend/config/ReportTemplateConfig.java \
        backend/src/main/java/com/marketai/backend/service/export/ReportFontProvider.java \
        backend/src/main/java/com/marketai/backend/util/ChartImageGenerator.java \
        backend/src/main/java/com/marketai/backend/service/export/PdfExporter.java \
        backend/src/test/java/com/marketai/backend/service/export/PdfExporterSampleTest.java
git commit -m "feat(report-export): 增加字体、图表图片与 PDF 导出" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 4: PPT 与 Excel 导出

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/service/export/PptExporter.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ExcelExporter.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/PptExporterSampleTest.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/ExcelExporterSampleTest.java`

**Interfaces:**
- Consumes: `ReportRenderVO`、`ReportExportOptions`、`ChartImageGenerator`、`ReportFontProvider`。
- Produces: `PptExporter`（ppt/pptx）、`ExcelExporter`（excel/xlsx）。

- [ ] **Step 1: 写 PPT 测试**

构造含 cover/trend_chart/table 的 render VO；导出到 `target/export-samples/sample.pptx`；用 `ZipFile` 断言包含：

- `ppt/slides/slide1.xml`
- `ppt/charts/chart1.xml`（原生图表）

- [ ] **Step 2: 写 Excel 测试**

导出 `sample.xlsx`；用 `XSSFWorkbook` 读回：

- sheet `报告概览` 首行包含报告标题；
- 存在 `趋势数据`/`表格数据`/`用户画像`（有对应 block 时）；
- 文件非空。

- [ ] **Step 3: 实现 `PptExporter`**

- 16:9，`XMLSlideShow`；每个 block 一张 slide；page_break 生成空白分隔页。
- cover：标题 + 副标题 + 品牌色装饰条。
- chart：`XSLFChart` + `XDDFChartData`（line/bar/pie/radar），数据来自 block.data；品牌色；失败时用 `ChartImageGenerator` PNG 回退。
- table：`XSLFTable`；persona/pain/opportunity/ai/rich_text：文本框（Jsoup 转纯文本）。
- 空数据 slide 显示“暂无数据”。
- 输出 `.pptx`。

- [ ] **Step 4: 实现 `ExcelExporter`**

- `XSSFWorkbook`；概览 sheet；按 block 类型写趋势/表格/画像 sheet；`includeRawAppendix` 追加“原始数据” sheet（block config/data JSON）。
- 表头品牌色；自动列宽；空 sheet 表头 + “暂无数据”。

- [ ] **Step 5: 测试通过**

Run: `cd backend && mvn test -Dtest=PptExporterSampleTest,ExcelExporterSampleTest`
Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/service/export/PptExporter.java \
        backend/src/main/java/com/marketai/backend/service/export/ExcelExporter.java \
        backend/src/test/java/com/marketai/backend/service/export/PptExporterSampleTest.java \
        backend/src/test/java/com/marketai/backend/service/export/ExcelExporterSampleTest.java
git commit -m "feat(report-export): 增加 PPT 与 Excel 导出" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 5: 异步导出任务、WebSocket 与下载

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/export/ExportReportRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/export/ExportTaskVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportExportTaskService.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ReportExportService.java`
- Create: `backend/src/main/java/com/marketai/backend/config/ReportExportConfig.java`
- Create: `backend/src/main/java/com/marketai/backend/event/ReportExportProgressEvent.java`
- Create: `backend/src/main/java/com/marketai/backend/ws/ReportExportWebSocketHandler.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/ReportExportV2Controller.java`
- Modify: `backend/src/main/java/com/marketai/backend/config/SecurityConfig.java`
- Modify: `backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/ReportExportServiceTest.java`

**Interfaces:**
- Consumes: `ReportMapper`、`ReportBlockValidator`、`ReportExportTaskMapper`、`ReportRenderService`、`ReportExporter` 列表、`ObjectMapper`。
- Produces: `ReportExportService.start(Long userId, Long reportId, ExportReportRequest)`、`getTask(...)`、`download(String token)`、`runTask(Long taskId)`；`ExportTaskVO`；`/ws/report-export`。

- [ ] **Step 1: 写 Service 测试**

Mock mapper/render/exporter，直接调用 `runTask`：

- `shouldCreateTaskWithSnapshotAndToken`：POST 快照保存 title/blocks/version；任务状态 pending。
- `shouldCompleteTaskAndExposeDownloadUrl`：导出器写文件；任务 completed/progress 100；下载 URL 带 token。
- `shouldFailTaskOnExporterError`：status failed、error 非空、无下载 URL。
- `shouldRejectOtherUsersTask`：getTask 返回 7011。
- `shouldRejectExpiredDownload`：expiresAt 过去 → 7012。
- `shouldAllowRepeatedDownload`：同一 token 两次读取均成功。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ReportExportServiceTest`
Expected: 编译失败。

- [ ] **Step 3: 实现任务编排**

`ReportExportService.start`：

1. 校验报告存在 + 归属（7001/7002）；归档允许。
2. `ReportSnapshot.from(report, blockValidator)`；`options` 合并。
3. 创建 task：`format`、`reportSnapshot`/`options` JSON、`status=pending`、`downloadToken=random 32-byte base64url`、`expiresAt=now+retentionDays`。
4. `executor.submit(() -> runTask(taskId))`；返回 `ExportTaskVO`。

`runTask`：

- `pending → running(10)`；解析 snapshot/options；`renderService.render`；查找 exporter；目标路径 `storageDir/{taskId}.{ext}`；progress 30/60/90；完成后写 `fileName`（`safeTitle_yyyyMMdd.ext`）、`filePath/fileSize`、`completed`、progress 100、completedAt。
- 失败：`failed`、error、无下载；清理临时文件。
- 发布 `ReportExportProgressEvent`；异常不抛到 executor。

`ReportExportTaskService`：create/update/find/cleanup；启动时把 running/pending 标记 failed（`ApplicationRunner`）。

`ReportExportV2Controller`：

- `POST /api/v2/reports/{id}/export` → `Result<ExportTaskVO>`。
- `GET /api/v2/reports/{id}/exports/{taskId}` → `Result<ExportTaskVO>`。
- `GET /api/v2/reports/exports/{token}/download` → `ResponseEntity<Resource>`，`Content-Disposition` 用 `URLEncoder.encode(fileName, UTF_8).replace("+","%20")`；`Cache-Control: no-store`。
- `Content-Type: application/octet-stream`。

- [ ] **Step 4: 执行器与 WS**

- `ReportExportConfig` 增加 `@Bean(name="reportExportExecutor", destroyMethod="close") ExecutorService`：`Executors.newVirtualThreadPerTaskExecutor()`；该文件在 Task 5 创建。
- `ReportExportWebSocketHandler extends TextWebSocketHandler`，按 `WebSocketAuthInterceptor.ATTR_USER_ID` 只向所有者发送；`@EventListener` 订阅 `ReportExportProgressEvent` 并广播。
- `WebSocketConfig` 注册 `/ws/report-export`，复用 `WebSocketAuthInterceptor`。
- `SecurityConfig` permit `/api/v2/share/**`、`/api/v2/reports/exports/*/download`。

- [ ] **Step 5: 测试通过**

Run: `cd backend && mvn test -Dtest=ReportExportServiceTest`
Expected: PASS。

- [ ] **Step 6: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/export/ExportReportRequest.java \
        backend/src/main/java/com/marketai/backend/vo/export/ExportTaskVO.java \
        backend/src/main/java/com/marketai/backend/service/export/ReportExportTaskService.java \
        backend/src/main/java/com/marketai/backend/service/export/ReportExportService.java \
        backend/src/main/java/com/marketai/backend/config/ReportExportConfig.java \
        backend/src/main/java/com/marketai/backend/event/ReportExportProgressEvent.java \
        backend/src/main/java/com/marketai/backend/ws/ReportExportWebSocketHandler.java \
        backend/src/main/java/com/marketai/backend/controller/ReportExportV2Controller.java \
        backend/src/main/java/com/marketai/backend/config/SecurityConfig.java \
        backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java \
        backend/src/test/java/com/marketai/backend/service/export/ReportExportServiceTest.java
git commit -m "feat(report-export): 增加异步导出任务与下载" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 6: 分享链接、密码与访问日志

**Files:**
- Create: `backend/src/main/java/com/marketai/backend/dto/export/ShareCreateRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/dto/export/ShareUpdateRequest.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/export/ShareSettingsVO.java`
- Create: `backend/src/main/java/com/marketai/backend/vo/export/ShareAccessLogVO.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/SharePasswordRateLimiter.java`
- Create: `backend/src/main/java/com/marketai/backend/service/export/ShareLinkService.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/ReportShareV2Controller.java`
- Create: `backend/src/main/java/com/marketai/backend/controller/SharePublicController.java`
- Modify: `backend/src/main/java/com/marketai/backend/entity/Report.java`
- Modify: `backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java`
- Test: `backend/src/test/java/com/marketai/backend/service/export/ShareLinkServiceTest.java`
- Test: `backend/src/test/java/com/marketai/backend/controller/SharePublicControllerTest.java`

**Interfaces:**
- Consumes: `ReportMapper`、`ReportRenderService`、`ReportShareAccessLogMapper`、`PasswordEncoder`、`RedisTemplate`、`ShareLinkProperties`。
- Produces: `ShareLinkService.create/update/disable/renderPublic/listLogs`；`ShareSettingsVO`；`ShareAccessLogVO`。

- [ ] **Step 1: 写 Share 测试**

Mock 依赖，断言：

- `shouldCreateTokenAndReturnUrl`：token 43 字符，shareUrl = base + `/share/` + token，permission view。
- `shouldHashPassword`：passwordEncoder.encode 被调用，返回 `hasPassword=true`。
- `shouldRejectNonViewPermission`：comment/edit → 400。
- `shouldRejectArchivedReport`：7008。
- `shouldRejectOtherOwner`：7002。
- `shouldReturnSameTokenWhenAlreadyShared`。
- `shouldUpdateAndClearPassword`：password 空字符串清 null。
- `shouldDisableShare`：token/password null，permission view。
- `shouldRequirePassword`：有密码无 header → 7009，记录 password_required，不增加限流。
- `shouldRejectWrongPassword`：7010，记录 password_invalid，限流计数。
- `shouldRateLimitAfter10WrongAttempts`：第 11 次 code 429。
- `shouldNotLogUnknownToken`：7008 且 mapper.insert 未调用。
- `shouldListLogsOnlyForOwner`。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=ShareLinkServiceTest`
Expected: 编译失败。

- [ ] **Step 3: 实现 DTO/VO/限流**

`ShareCreateRequest`：`String permission`、`String password`。
`ShareUpdateRequest`：`String permission`、`String password`（null=保持，空=清除）。
`ShareSettingsVO`：`shareUrl, token, permission, hasPassword`。
`ShareAccessLogVO`：`id, ip, userAgent, referer, status, createdAt`。
`SharePasswordRateLimiter`：Redis key `share:pwd:{token}:{ip}`；`checkAllowed`/`recordFailure`/`clear`；过期 15 分钟；超限抛 `BusinessException(429, "分享密码尝试次数过多")`。

- [ ] **Step 4: 实现 ShareLinkService**

- `create`：owner + archived check；已有 token 返回现有；token 生成；password 4–64 校验；BCrypt；update report（`shareToken`/`sharePassword`/`sharePermission=view`）。
- `update`：owner；必须已有 token；permission 只 view；password null 保持、空清除、非空重设。
- `disable`：清 token/password，permission view。
- `renderPublic(token, password, ip, ua, referer)`：token 查报告；null/archived → 7008（不写日志）；密码校验；成功渲染 + success 日志 + clear rate limit；缺密码 7009 + log；错误 7010 + recordFailure + log。
- `listLogs`：owner；分页。
- `Report. shareToken/sharePassword` 加 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`，保证清空落库；`ReportServiceImpl.archive` 归档时清 share 字段。

- [ ] **Step 5: 控制器与放行**

`ReportShareV2Controller`：

- `POST/PUT/DELETE /api/v2/reports/{id}/share`
- `GET /api/v2/reports/{id}/share/access-logs?page&size`

`SharePublicController`：

- `GET /api/v2/share/{token}`；`@RequestHeader(value="X-Share-Password", required=false)`；`HttpServletRequest`；返回 `ResponseEntity<Result<ShareRenderVO>>`，`Cache-Control: no-store`。

`SecurityConfig` permit `/api/v2/share/**`、下载路径。

- [ ] **Step 6: 公开控制器测试**

`SharePublicControllerTest` 直接调用 Controller（mock service）：

- 无密码成功返回 `ShareRenderVO`；
- 7009/7010/7008 透传；
- 响应头包含 `Cache-Control: no-store`；
- 不返回 `userId/sharePassword` 字段（VO 结构断言）。

Run: `cd backend && mvn test -Dtest=ShareLinkServiceTest,SharePublicControllerTest`
Expected: PASS。

- [ ] **Step 7: 提交**

```bash
git add backend/src/main/java/com/marketai/backend/dto/export/ShareCreateRequest.java \
        backend/src/main/java/com/marketai/backend/dto/export/ShareUpdateRequest.java \
        backend/src/main/java/com/marketai/backend/vo/export/ShareSettingsVO.java \
        backend/src/main/java/com/marketai/backend/vo/export/ShareAccessLogVO.java \
        backend/src/main/java/com/marketai/backend/service/export/SharePasswordRateLimiter.java \
        backend/src/main/java/com/marketai/backend/service/export/ShareLinkService.java \
        backend/src/main/java/com/marketai/backend/controller/ReportShareV2Controller.java \
        backend/src/main/java/com/marketai/backend/controller/SharePublicController.java \
        backend/src/main/java/com/marketai/backend/entity/Report.java \
        backend/src/main/java/com/marketai/backend/service/impl/ReportServiceImpl.java \
        backend/src/test/java/com/marketai/backend/service/export/ShareLinkServiceTest.java \
        backend/src/test/java/com/marketai/backend/controller/SharePublicControllerTest.java
git commit -m "feat(report-share): 增加分享链接、密码与访问日志" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 7: 前端导出接口、进度与 ExportPanel

**Files:**
- Modify: `frontend/src/types/report.ts`
- Modify: `frontend/src/api/report.ts`
- Modify: `frontend/src/api/request.ts`（`publicGet`）
- Create: `frontend/src/composables/useReportExport.ts`
- Modify: `frontend/src/components/reports/ExportPanel.vue`
- Modify: `frontend/src/views/reports/ReportEditView.vue`
- Test: `cd frontend && npm run build`

**Interfaces:**
- Consumes: Task 5 导出接口、Task 6 分享接口。
- Produces: `reportApi.exportReport/getExportTask/createShare/updateShare/deleteShare/getShare/listShareLogs`；`useReportExport`；ExportPanel `reportId`/`beforeExport`。

- [ ] **Step 1: 类型与 API**

`types/report.ts` 增加：

```ts
export type ExportFormat = 'pdf' | 'ppt' | 'excel'
export interface ExportOptions { showDataSources?: boolean; showCharts?: boolean; showLogo?: boolean; includeRawAppendix?: boolean }
export interface ExportTask { taskId: number; format: ExportFormat; status: 'pending'|'running'|'completed'|'failed'; progress: number; fileName?: string; downloadUrl?: string; error?: string; expiresAt?: string; createdAt?: string; completedAt?: string }
export interface ShareSettings { shareUrl: string; token: string; permission: 'view'; hasPassword: boolean }
export interface ShareRender { id: number; title: string; description?: string; coverConfig: CoverConfig; settings: ReportSettings; blocks: ReportBlock[]; permission: 'view'; version: number; createdAt?: string; updatedAt?: string; watermark: string }
export interface ShareAccessLog { id: number; ip?: string; userAgent?: string; referer?: string; status: string; createdAt: string }
```

`api/report.ts` 增加对应方法；`getShare(token, password?)` 使用 `publicGet`，header `X-Share-Password`。

`request.ts` 增加 `publicGet<T>(url, params?, headers?)`：独立 axios 实例，不带 JWT、不做 401 跳转；非 0 code reject `Object.assign(new Error(message), { code })`。

- [ ] **Step 2: 实现 `useReportExport`**

```ts
export function useReportExport(reportId: Ref<number>) {
  const tasks = ref<ExportTask[]>([])
  const active = computed(...)
  async function start(format: ExportFormat, options: ExportOptions): Promise<void>
  function updateFromMessage(message: ExportTask): void
  // WebSocket /ws/report-export?token=... + 3s polling; completed -> window.open(downloadUrl)
}
```

- WS 断开自动重连；按 taskId 合并；组件卸载关闭；任务完成后停止轮询。
- 下载 URL 用 `new URL(downloadUrl, window.location.origin).toString()`。

- [ ] **Step 3: ExportPanel**

- props `reportId`、`beforeExport`。
- 点击导出：`if (!(await beforeExport())) return`；对选中的 PDF/PPT/Excel 逐个 `start`；显示任务进度/状态；完成后自动下载。
- 保留品牌设置、Logo URL/上传、定时生成占位；分享按钮 emit `share`。

- [ ] **Step 4: 页面接线**

`ReportEditView` 传 `:report-id="reportId"`、`:before-export="saveNow"`；`@share="shareOpen = true"`（ShareDialog 在 Task 8 实现，先保留占位/事件）。

- [ ] **Step 5: 构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/types/report.ts frontend/src/api/report.ts frontend/src/api/request.ts \
        frontend/src/composables/useReportExport.ts \
        frontend/src/components/reports/ExportPanel.vue \
        frontend/src/views/reports/ReportEditView.vue
git commit -m "feat(report-export): 接入前端导出任务与进度" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 8: ShareDialog、公开分享页与只读渲染

**Files:**
- Create: `frontend/src/components/reports/ShareDialog.vue`
- Create: `frontend/src/views/share/ShareView.vue`
- Modify: `frontend/src/App.vue`
- Modify: `frontend/src/router/index.ts`
- Modify: `frontend/src/components/reports/BlockRenderer.vue`
- Modify: `frontend/src/components/reports/blocks/ScoreBlock.vue`
- Modify: `frontend/src/components/reports/blocks/TableBlock.vue`
- Modify: `frontend/src/components/reports/blocks/PersonaBlock.vue`
- Modify: `frontend/src/components/reports/blocks/PainPointsBlock.vue`
- Modify: `frontend/src/components/reports/blocks/OpportunityGridBlock.vue`
- Modify: `frontend/src/views/reports/ReportEditView.vue`
- Test: `cd frontend && npm run build`

**Interfaces:**
- Consumes: Task 7 API/publicGet；Task 6 share endpoints。
- Produces: `ShareDialog`；`/share/:token`；`BlockRenderer useDemoData`。

- [ ] **Step 1: `useDemoData` 透传**

`BlockRenderer` 增加 `useDemoData?: boolean`（默认 true）；`resolvedData = useDemoData ? getPreviewData(block) : block.data`；传给所有子 block。Score/Table/Persona/PainPoints/OpportunityGrid 增加 `useDemoData?: boolean`（默认 true）；false 且 data 为空时显示“暂无数据”，不回退示例。

- [ ] **Step 2: ShareDialog**

- props `open`、`reportId`、`shareToken`、`hasPassword`。
- 创建/更新/关闭分享；权限显示“只读（view）”；密码输入 4–64；显示 shareUrl + 复制；关闭分享 confirm。
- 访问日志最近 10 条：`reportApi.listShareLogs(reportId,1,10)`；显示 IP/时间/referer/status。
- 成功后 emit `updated`，页面刷新报告详情/分享状态。

- [ ] **Step 3: ShareView**

- 路由 `/share/:token`，`meta: { layout:'public', title:'分享报告' }`。
- `publicGet` 加载；7009 弹密码框；7008/7010 错误；`X-Share-Password`。
- A4 白纸；按 `settings.showCharts` 过滤图表 block；`BlockRenderer` 列表，`editable=false`、`use-demo-data=false`、`show-logo`/`show-data-sources` 来自 settings；顶部水印“由 MarketAI 生成”。
- 不显示编辑/导出/导航。

- [ ] **Step 4: 公开布局与路由**

`App.vue`：`layout === 'public'` 时直接 `<RouterView />`，不套 MainLayout。
`router/index.ts` 增加 `/share/:token`（无 requiresAuth），放在 catch-all 前。

- [ ] **Step 5: 页面接线**

`ReportEditView` 的 `@share` 打开 ShareDialog，传当前 reportId/shareToken/hasPassword；分享更新后刷新。

- [ ] **Step 6: 构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 7: 提交**

```bash
git add frontend/src/components/reports/ShareDialog.vue \
        frontend/src/views/share/ShareView.vue \
        frontend/src/App.vue frontend/src/router/index.ts \
        frontend/src/components/reports/BlockRenderer.vue \
        frontend/src/components/reports/blocks/ScoreBlock.vue \
        frontend/src/components/reports/blocks/TableBlock.vue \
        frontend/src/components/reports/blocks/PersonaBlock.vue \
        frontend/src/components/reports/blocks/PainPointsBlock.vue \
        frontend/src/components/reports/blocks/OpportunityGridBlock.vue \
        frontend/src/views/reports/ReportEditView.vue
git commit -m "feat(report-share): 增加分享管理弹窗与公开分享页" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

---

### Task 9: 文档、迁移与全量验证

**Files:**
- Modify: `docs/03-api-design.md`
- Modify: `CLAUDE.md`
- Modify: `docs/05-deployment.md`
- Add: `docs/superpowers/specs/2026-12-04-report-export-share-design.md`
- Add: `docs/superpowers/plans/2026-12-04-report-export-share.md`

**Interfaces:**
- Consumes: Task 1–8 的实现。
- Produces: 文档与最终验证。

- [ ] **Step 1: 文档**

- `docs/03-api-design.md`：10 个导出/分享接口、异步协议、下载 token、访问日志、错误码 7008–7014。
- `CLAUDE.md`：报告导出/分享章节（RenderService、任务表、WS、公开接口、字体、分享只读）。
- `docs/05-deployment.md`：`REPORT_EXPORT_DIR`、字体、下载 volume、`SHARE_BASE_URL`。
- 提交 spec/plan。

- [ ] **Step 2: 全量后端测试**

Run: `cd backend && mvn test`
Expected: 现有测试 + 新增测试全部通过。

- [ ] **Step 3: 示例导出**

Run: `cd backend && mvn test -Dtest=PdfExporterSampleTest,PptExporterSampleTest,ExcelExporterSampleTest`
Expected: 生成 `target/export-samples/sample.pdf/pptx/xlsx`；字体缺失时测试跳过并说明，不算通过。

- [ ] **Step 4: 前端构建**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 5: 工作区检查**

Run: `git status --porcelain`
Expected: 不出现 `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、`frontend/src/types/*.d.ts` 被 stage。

- [ ] **Step 6: 提交**

```bash
git add docs/03-api-design.md CLAUDE.md docs/05-deployment.md \
        docs/superpowers/specs/2026-12-04-report-export-share-design.md \
        docs/superpowers/plans/2026-12-04-report-export-share.md
git commit -m "docs(report-export): 补充导出与分享说明" \
           -m "Co-Authored-By: Claude Code <noreply@anthropic.com>"
```

## 手工验收（Task 9 后）

1. 编辑器打开报告 → 修改内容 → 立即点导出：应先保存成功，再出现任务进度。
2. PDF 下载后中文可读、图表存在、文件名中文正确（URL 编码）。
3. PPT 打开有 slide 和原生图表；Excel 打开有概览与数据 sheet。
4. 分享弹窗开启 view 分享、复制链接；无痕窗口访问 `/share/{token}` 显示只读报告与水印。
5. 设置密码后，无密码访问弹密码框；错误密码提示；连续错误触发 429。
6. 关闭分享后旧链接 7008；归档报告后旧链接 7008。
7. 导出中断网/刷新页面后，重新进入仍可通过任务查询/重试下载。
8. 分享页 `showCharts=false` 不显示图表；不显示示例分数/画像（空数据显示暂无数据）。

## 自检记录

- **Spec 覆盖**：Task 1 表/依赖/配置；Task 2 真实数据解析；Task 3 PDF/字体/图表；Task 4 PPT/Excel；Task 5 异步/WS/下载；Task 6 分享/密码/日志；Task 7 前端导出；Task 8 分享页/只读；Task 9 文档/验证。
- **类型一致性**：`ReportSnapshot` → `ReportRenderVO` → 三个 exporter；`ReportExporter` 接口在 Task 2 定义、Task 3/4 实现、Task 5 消费；前端 `ExportTask` 与 `ExportTaskVO` 字段一致。
- **Review Focus 覆盖**：数据契约（Task 2 + Task 8）、快照/异步（Task 5）、分享安全（Task 6）、真实文件（Task 3/4/9）、前端闭环（Task 7/8）。
- **风险**：字体资产可能阻塞；PPT 原生图表 API 复杂时回退 PNG；无浏览器 smoke 时不得声称运行时已验证。
