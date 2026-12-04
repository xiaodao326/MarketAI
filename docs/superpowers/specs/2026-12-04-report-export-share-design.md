# 报告导出与在线分享设计

> 状态：已实现 | 日期：2026-12-04 | 范围：后端 + 前端

## 1. 意图与目标

为 MarketAI 报告增加可交付能力：导出 PDF / PPT / Excel，生成只读在线分享链接，并记录分享访问。导出与分享共用一套服务端渲染数据，避免编辑器和导出结果各算各的。

**本阶段目标**

- 新增 `ReportRenderService`：按报告 `blocks[].config` 从真实项目数据（趋势、洞察、画像）解析出 `blocks[].data`，供导出和分享共用。
- 新增 `ChartImageGenerator`：用 JFreeChart 生成 PNG，供 PDF 使用。
- PDF：Thymeleaf HTML + OpenHTMLToPDF，中文字体嵌入，图表 PNG 内嵌。
- PPT：Apache POI XSLF，每类 block 一张 slide；图表优先原生 `XSLFChart`，不支持时回退为图片。
- Excel：POI XSSF，概览 + 趋势/表格/画像 sheet，可选原始数据附录。
- 导出统一异步：创建任务 → 虚拟线程执行 → WebSocket 推送进度 → 不可猜的限时下载 token 取文件。
- 分享：生成 `share_token`、可选 BCrypt 密码、只读 `RenderVO`；公开 `GET /api/v2/share/{token}`。
- 访问日志：记录 IP、时间、referer、user-agent、成功/失败原因；所有者可分页查看。
- 前端：ExportPanel 接真实导出进度；新增 ShareDialog 管理分享；新增 `/share/:token` 公开只读页。

**非目标**

- 分享 `comment`/`edit` 权限的写入能力：本阶段只支持 `view`；创建/更新传入其他值返回参数错误。
- 真正 AI 优化、定时生成、评论、协作编辑。
- 将导出文件永久保存或提供历史导出列表；文件 7 天后清理。
- 服务端抓取任意 Logo URL（SSRF 风险）：仅支持 data URL 或跳过远程 Logo。

**反面目标**

- 导出/分享使用空的 `blocks.data`，生成空白报告。
- 为了同步返回文件让大报告阻塞请求线程 10 秒以上。
- 公开分享接口泄露 `user_id`、密码哈希或编辑字段。
- 把密码尝试做成无限次暴力破解入口。
- 导出文件放在可猜测的静态路径下。

## 2. 现状与约束

- 报告实体 `reports` 已有 `share_token`、`share_password`（BCrypt）、`share_permission`；`ReportVO` 不返回哈希。
- `ReportBlockValidator` 负责 JSON 解析/校验；`ReportRenderService` 直接复用其读写方法。
- 现有数据来源：
  - `DashboardService.getTrend(projectId, timeRange, metrics)`、`getTopKeywords`、`getMetrics`。
  - `InsightReportMapper` 最新 completed 报告（`marketFitScore`、`painPoints`、`opportunities`）。
  - `PersonaMapper` 按 `project_id` 查询画像。
- `CollectorScheduler` 等已有 `@Scheduled`；本阶段新增虚拟线程导出执行器。
- `SecurityConfig` 目前所有接口需认证；公开分享与下载需要放行。
- `WebSocketConfig` + `WebSocketAuthInterceptor` 已支持 JWT 握手；新增 `/ws/report-export`。
- 现有 POI 5.2.5；未安装 OpenHTMLToPDF、Thymeleaf、JFreeChart、Jsoup。
- 仓库没有中文字体；Docker 运行镜像也没有中文字体。
- 本地 Windows 有 `C:/Windows/Fonts/simhei.ttf`（测试可用）；生产需提供开源中文字体 TTF。

## 3. 实现方式（已选定）

| 决策 | 选择 | 理由 |
|---|---|---|
| 图表/数据来源 | **后端解析真实项目数据** | 导出与分享共用，避免前端示例数据进入正式报告 |
| 图表图片 | **JFreeChart** 服务端生成 PNG | 无 Node/无头浏览器依赖，适合异步任务 |
| PDF | **OpenHTMLToPDF + Thymeleaf** | Apache 2.0；HTML/CSS 布局比直接绘制可控 |
| PPT | **POI XSLF 原生图表**，失败回退 PNG | 满足可编辑 PPT 图表要求 |
| 导出执行 | **统一全异步 + WebSocket** | 大报告不阻塞请求；前后端一套协议 |
| 文件存储 | **本地目录 + Docker volume + 7 天清理** | 简单可靠；不把大二进制塞 DB/Redis |
| 分享权限 | **仅 view** | 无评论/公开编辑接口，避免“看似支持” |
| 分享密码 | **BCrypt + Redis 尝试限流** | 基本防暴力破解 |
| 中文字体 | **可配置 TTF 路径 + 随包/镜像提供** | PDF/JFreeChart 都需要同一字体 |

## 4. 数据模型

### 4.1 `report_export_tasks`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK | |
| user_id | BIGINT | NOT NULL | 任务所有者 |
| report_id | BIGINT | NOT NULL | |
| format | VARCHAR(20) | NOT NULL | pdf/ppt/excel |
| report_snapshot | JSON | NOT NULL | POST 时的报告快照：projectId/title/description/coverConfig/settings/blocks/version |
| options | JSON | NOT NULL | 本次导出的 showDataSources/showCharts/showLogo/includeRawAppendix |
| status | VARCHAR(20) | NOT NULL DEFAULT 'pending' | pending/running/completed/failed |
| progress | INT | NOT NULL DEFAULT 0 | 0-100 |
| file_name | VARCHAR(255) | NULL | 下载文件名 |
| file_path | VARCHAR(500) | NULL | 服务端路径 |
| file_size | BIGINT | NULL | 字节 |
| download_token | VARCHAR(64) | NULL, UNIQUE | 不可猜的下载 token（7 天有效，可重复下载） |
| error_message | TEXT | NULL | |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| completed_at | DATETIME | NULL | |
| expires_at | DATETIME | NULL | 默认创建 + 7 天 |

索引：`(user_id, created_at)`、`(report_id)`、`download_token` 唯一、`(status)`。外键 report/user `ON DELETE CASCADE`。

### 4.2 `report_share_access_logs`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK | |
| report_id | BIGINT | NOT NULL | |
| share_token | VARCHAR(64) | NOT NULL | 冗余 token，便于按链接统计 |
| ip | VARCHAR(45) | NULL | IPv4/IPv6 |
| user_agent | VARCHAR(500) | NULL | |
| referer | VARCHAR(500) | NULL | |
| status | VARCHAR(20) | NOT NULL | success/password_required/password_invalid（未知 token 不落库） |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |

索引：`(report_id, created_at)`、`(share_token, created_at)`；外键 report `ON DELETE CASCADE`。

### 4.3 迁移

- `db/init.sql` 追加两张表；`db/migrations/2026-12-04-report-export-share.sql` 同 DDL，`CREATE TABLE IF NOT EXISTS`。
- 生产手动执行；文档更新。

## 5. 依赖与配置

Maven 新增：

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

POI 已存在，不重复引入。

配置默认值在 `ReportExportProperties` / `ShareLinkProperties` 中（`application.yml` 未写这些节点），环境变量通过 Spring Boot relaxed binding 覆盖，实际可用变量名为：

```yaml
marketai:
  export:
    storage-dir: /tmp/marketai-exports              # MARKETAI_EXPORT_STORAGE_DIR
    retention-days: 7                               # MARKETAI_EXPORT_RETENTION_DAYS
    font-path: classpath:fonts/NotoSansSC-Regular.ttf  # MARKETAI_EXPORT_FONT_PATH
    font-family: Noto Sans SC                       # MARKETAI_EXPORT_FONT_FAMILY
  share:
    base-url: http://localhost:5173                 # MARKETAI_SHARE_BASE_URL
    password-max-attempts: 10                       # MARKETAI_SHARE_PASSWORD_MAX_ATTEMPTS
    password-window-minutes: 15                     # MARKETAI_SHARE_PASSWORD_WINDOW_MINUTES
```

不要使用旧草案中的 `REPORT_EXPORT_DIR` / `SHARE_BASE_URL`：它们不会绑定到上述配置类。生产部署必须设置 `MARKETAI_SHARE_BASE_URL` 为实际前端域名。

字体：实现时把 OFL 授权的 `NotoSansSC-Regular.ttf` 放到 `backend/src/main/resources/fonts/`；`ReportFontProvider` 优先读 classpath，再读 `marketai.export.font-path` 文件路径。若字体资产无法获取或缺失，导出任务失败并给出明确错误，不生成豆腐块 PDF；不要提交非授权系统字体。

## 6. 服务端渲染数据

### 6.1 `ReportRenderService`

输入 `Report`，输出内部 `ReportRenderVO`：

```java
class ReportRenderVO {
  Long id; Long projectId; String title; String description;
  CoverConfig coverConfig; ReportSettings settings;
  List<ReportBlock> blocks; // data 已填充
  Integer version; LocalDateTime createdAt; LocalDateTime updatedAt;
}
```

`ReportDataResolver` 按 type 填充 `block.data`；任何单块解析失败只记录日志并返回空数据，不让整份报告导出失败。

**数据形状以前端现有 block 组件读取的契约为准**（`frontend/src/components/reports/blocks/`），resolver 负责把项目实体映射成这些形状：

| type | data 来源/结构 |
|---|---|
| cover | 无 data；标题/副标题由报告 coverConfig 提供 |
| score | 最新 completed insight 的 `marketFitScore` → `{score, breakdown:[{name,value}]}`（dimensions 四项） |
| trend_chart | `DashboardService.getTrend(projectId, timeRange, metrics)` → `{categories: dates, series:[{name,data}]}`；尊重 config.metrics/timeRange |
| bar_chart | 同 trend 的时间序列（尊重 config.metrics/timeRange），用柱状展示；`{categories, series}` |
| pie_chart | `getTopKeywords(projectId, 10)` → `{series:[{name:keyword,value:volume}]}`；config.metric 在服务端暂作展示标签，不改变数据 |
| radar | `getMetrics` 四项指标 → `{indicators:[{name,max:100}], series:[{name:'指标', values:[0-100]}]}`；计数类按四项最大值归一化，sentiment 本身 0-100；config.metrics 至少 3 项时按它筛选，否则用全部四项 |
| table | `getTopKeywords` → 行按 `config.columns` 生成；默认列 `['指标','数值','变化']` 映射 keyword/volume/delta，自定义列按顺序填充前三列，缺省为空 |
| persona | `PersonaMapper` 按 projectId → `{personas:[{name,role,age:number|null,ageRange,marketShare,tags:string[],quote,goals}]}`；`age` 从 ageRange 解析首个数字，`tags` 取 goals 前 3 项 |
| pain_points | 最新 insight `painPoints` → `{items:[{title,severity:1-5,description,evidence}]}`；high=5、medium=3、low=1 |
| opportunity_grid | 最新 insight `opportunities` → `{items:[{title,impact:1-5,effort:1-5,description,tags}]}`；high_value=impact5/effort3、blue_ocean=4/2、differentiation=3/4，title=name |
| ai_insight | `config.content`；为空则空 |
| rich_text | `config.html`，经 Jsoup 白名单清洗后供 PDF/PPT；VO 保留原 HTML 给分享页 |
| page_break | 无 data |

- `showDataSources`：导出模板在图表/表格下方追加“数据来源：MarketAI 聚合数据”；分享页为 ScoreBlock 的数据源标签。`showCharts`：导出/分享省略 trend/bar/pie/radar；`showLogo`：省略封面 Logo。编辑模式不受影响。
- 分享页必须关闭示例数据：`BlockRenderer` 及子 block 增加 `useDemoData` prop（默认 true）；ShareView 传 false，data 为空时显示“暂无数据”，不显示 ScoreBlock 82 分之类的假数据。
- 无数据时返回空数组/空对象；导出模板显示“暂无数据”。

- `settings.showCharts=false`：导出/分享不渲染图表类 block；`showLogo=false`：不渲染封面 Logo；`showDataSources=false`：不渲染数据来源注释。编辑模式不受影响。
- 无数据时返回空数组/空对象；导出模板显示“暂无数据”，不伪造示例数据。

### 6.2 分享 `ShareRenderVO`

公开返回：

```java
class ShareRenderVO {
  Long id; String title; String description;
  CoverConfig coverConfig; ReportSettings settings;
  List<ReportBlock> blocks; // data 已解析
  String permission; // view
  Integer version; LocalDateTime createdAt; LocalDateTime updatedAt;
  String watermark; // "由 MarketAI 生成"
}
```

不返回 `userId`、`shareToken`、`sharePassword`、`hasSharePassword` 之外的任何编辑/归属字段。

## 7. 导出管线

### 7.1 接口与任务

`POST /api/v2/reports/{id}/export`

```json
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

响应（始终异步）：

```json
{ "taskId": 12, "status": "pending" }
```

- 校验报告归属；格式仅 pdf/ppt/excel。
- **options 优先级**：请求 `options` 中显式非空字段覆盖报告 `settings`；未传字段回退 `settings`；`includeRawAppendix` 默认 false。ExportPanel 的三个内容开关继续写回报告设置，导出时把当前值作为 options 传入，保证“所见即所得”。
- **快照语义**：POST 时把 `projectId/title/description/coverConfig/settings/blocks/version` 序列化为 `report_snapshot`（JSON），worker 只读快照，不再读最新报告；数据解析以快照的 projectId 为准。前端在 POST 前必须 `await saveNow()`，保存失败不创建任务。
- 创建 `report_export_tasks`，提交虚拟线程执行器，立即返回。
- 任务流程：pending → running(10) → render(30) → export(60) → write(90) → completed(100)；失败 failed + error；`progress` 必须落库。
- **状态查询**：`GET /api/v2/reports/{id}/exports/{taskId}`（所有者）返回 `ExportTaskVO`，供 WS 断线、页面刷新和轮询兜底。前端同时用 WS + 每 3 秒轮询，任务结束后停止。
  `ExportTaskVO = { taskId, format, status, progress, fileName, downloadUrl, error, expiresAt, createdAt, completedAt }`。
- **下载 token 语义**：不可猜的 7 天有效 bearer URL，**不是一次性消费**；浏览器重试/重复点击/WS 重连后都可再次下载。下载接口支持普通 GET，不做 Range 保证。
- WebSocket `/ws/report-export` 只向任务所有者推送：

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

- 下载：`GET /api/v2/reports/exports/{downloadToken}/download`，公开但 token 不可猜；校验 completed、未过期；`Content-Disposition: attachment; filename*=UTF-8''...`。
- 归档报告：允许所有者导出；快照仍按请求时报告内容。新建/更新分享对归档报告拒绝（复用 7008 语义），归档时清空分享设置。
- 文件名：`{sanitizedTitle}_{yyyyMMdd}.{ext}`；服务端实际路径用 `taskId.ext`，避免路径注入。
- 任务/文件保留 7 天；每日 03:00 清理过期任务与文件。

### 7.2 导出器接口

```java
interface ReportExporter {
  String format();
  String extension();
  void export(ReportRenderVO report, ReportExportOptions options,
              Path target, ProgressCallback progress) throws Exception;
}
```

`ReportExportService` 选择 exporter，统一更新任务状态并发布 `ReportExportProgressEvent`。

### 7.3 PDF（OpenHTMLToPDF）

- Thymeleaf 模板 `resources/templates/report/export.html`。
- A4、页边距、封面、每个 block 一节；`page_break` 用 `page-break-before: always`。
- 图表 block 调 `ChartImageGenerator` 生成 PNG → base64 `data:image/png;base64,...`。
- 表格/画像/痛点/机会用 HTML 表格/卡片；富文本用 Jsoup 清洗后 `th:utext`。
- 字体：`ReportFontProvider` 加载 TTF；`PDFBoxFontResolver.useFont(file)`；CSS `font-family` 使用配置的字体族；中文必须可嵌入。
- Logo：仅支持 `data:image/...;base64`；远程 URL 跳过（避免 SSRF），封面用品牌色/标题替代。
- 输出 `byte[]`/`OutputStream`。

### 7.4 PPT（POI XSLF）

- 16:9 幻灯片；每个 block 至少一张 slide；`page_break` 生成空白分页 slide。
- cover → 标题页（标题、副标题、品牌色装饰条）。
- 图表：`XSLFChart` 原生 line/bar/pie/radar；数据来自 resolved data；品牌色；失败时回退 `ChartImageGenerator` PNG。
- 表格：`XSLFTable`；画像/痛点/机会 → 文本框/项目符号。
- 富文本/AI 文本：Jsoup 转纯文本后放入文本框。
- 空数据 slide 显示“暂无数据”。

### 7.5 Excel（POI XSSF）

- Sheet 1 `报告概览`：标题、描述、生成时间、版本、分享链接（若有）、block 数。
- Sheet `趋势数据`：trend_chart/bar/pie/radar 的 categories/series 展开。
- Sheet `表格数据`：table rows。
- Sheet `用户画像`：persona 字段。
- `includeRawAppendix=true` 时追加 `原始数据` sheet（每个 block 的 config/data JSON 一行）。
- 无数据的 sheet 只保留表头 + “暂无数据”。

### 7.6 服务端图表（`ChartImageGenerator`）

- JFreeChart 1.5.4；line/bar/pie/radar；800×450；品牌色。
- 中文用 `ReportFontProvider` 同一 TTF；`Font.createFont(TRUETYPE_FONT, file)`。
- 输出 PNG `byte[]`；PDF 用 base64；PPT 回退时用 `XSLFPictureData`。
- 数据为空时返回 null，由导出器渲染“暂无数据”。

## 8. 分享

### 8.1 接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/v2/reports/{id}/share` | 所有者 | 创建分享；若已存在返回现有设置/更新？见下 |
| PUT | `/api/v2/reports/{id}/share` | 所有者 | 更新权限/密码 |
| DELETE | `/api/v2/reports/{id}/share` | 所有者 | 关闭分享（清 token/password） |
| GET | `/api/v2/share/{token}` | 公开 | 渲染数据；密码用 `X-Share-Password` |
| GET | `/api/v2/reports/{id}/share/access-logs` | 所有者 | 分页访问日志 |

创建请求：

```json
{ "permission": "view", "password": "optional" }
```

- `permission` 只接受 `view`；`comment`/`edit` 返回 400（当前未开放）。
- 已分享时 POST 返回已有 `shareUrl/token`（不重复生成），设置变更走 PUT。
- PUT：`permission` 可空；`password` null=保持，空字符串=清除，非空=替换为 BCrypt。
- DELETE：`share_token`、`share_password` 置 null，`share_permission` 回 `view`。
- **归档语义**：归档报告不允许 POST/PUT 分享；`ReportServiceImpl.archive` 同时清空 shareToken/sharePassword。已有分享链接访问返回 7008。
- `shareUrl = marketai.share.base-url + /share/{token}`。
- Token：32 字节 `SecureRandom` Base64 URL 无填充（43 字符），唯一索引兜底，冲突重试 3 次。
- 密码规则：4–64 个字符（BCrypt 72 字节上限内）；只接受字符串。密码为空/null 表示不设密码。

公开读取：

- token 不存在/已关闭/归档 → 7008 `SHARE_NOT_FOUND`（不泄露报告是否存在）；**未知 token 不写访问日志**，避免未认证 DB 写入和日志膨胀。
- 有密码且缺 header → 7009 `SHARE_PASSWORD_REQUIRED`；记录 `password_required` 日志，但**不计入限流**。
- 密码错误 → 7010 `SHARE_PASSWORD_INVALID`；记录 failed 日志并计数。
- 密码尝试限流：Redis key `share:pwd:{token}:{ip}`，15 分钟最多 10 次**错误**尝试；成功登录清零；超限返回 envelope `code=429`（与现有业务错误一致，HTTP 200）。
- 成功返回 `ShareRenderVO`；记录 success 日志，并清零该 IP 的失败计数。
- IP 解析（实现见 `SharePublicController.resolveIp`）：优先 `X-Real-IP`，其次 `X-Forwarded-For` 最后一跳（可信代理追加的地址），最后回退 `remoteAddr`；结果截断到 45 字符。**不要取 XFF 首个值**——首值可由客户端伪造，会绕过按 IP 的密码尝试限流；后端 8080 也不应直接暴露公网。
- UA/referer 截断到列宽（500 字符）。
- 响应加 `Cache-Control: no-store`。

### 8.2 访问日志

- 记录 success/password_required/password_invalid；未知 token 不落库；写日志失败只 WARN，不影响访问。
- 所有者日志接口返回分页 `records/total/page/size/pages`；字段 id/ip/userAgent/referer/status/createdAt。
- 前端 ShareDialog 显示最近 10 条与总数。

## 9. 错误码（新增 7xxx）

| 码 | 名称 | 消息 |
|---|---|---|
| 7008 | SHARE_NOT_FOUND | 分享链接不存在或已关闭 |
| 7009 | SHARE_PASSWORD_REQUIRED | 该分享需要密码 |
| 7010 | SHARE_PASSWORD_INVALID | 分享密码错误 |
| 7011 | EXPORT_TASK_NOT_FOUND | 导出任务不存在 |
| 7012 | EXPORT_DOWNLOAD_EXPIRED | 下载链接已过期 |
| 7013 | EXPORT_GENERATION_FAILED | 报告导出失败 |
| 7014 | EXPORT_FORMAT_INVALID | 不支持的导出格式 |

## 10. 后端文件结构

```
backend/src/main/java/com/marketai/backend/
  controller/ReportExportV2Controller.java
  controller/ReportShareV2Controller.java
  controller/SharePublicController.java
  service/export/ReportExportService.java
  service/export/ReportRenderService.java
  service/export/ReportDataResolver.java
  service/export/ReportExporter.java
  service/export/PdfExporter.java
  service/export/PptExporter.java
  service/export/ExcelExporter.java
  service/export/ShareLinkService.java
  service/export/ReportFontProvider.java
  service/export/ReportExportTaskService.java
  util/ChartImageGenerator.java
  entity/ReportExportTask.java
  entity/ReportShareAccessLog.java
  mapper/ReportExportTaskMapper.java
  mapper/ReportShareAccessLogMapper.java
  dto/export/ExportReportRequest.java
  dto/export/ShareCreateRequest.java
  dto/export/ShareUpdateRequest.java
  vo/export/ReportRenderVO.java
  vo/export/ShareRenderVO.java
  vo/export/ExportTaskVO.java
  vo/export/ShareSettingsVO.java
  vo/export/ShareAccessLogVO.java
  ws/ReportExportWebSocketHandler.java
  event/ReportExportProgressEvent.java
backend/src/main/resources/templates/report/export.html
backend/src/main/resources/fonts/NotoSansSC-Regular.ttf   # OFL，必需资产
```

## 11. 前端

### 11.1 API/类型

- `types/report.ts` 增加 `ExportFormat`、`ExportTask`、`ShareSettings`、`ShareRender`、`ShareAccessLog`。
- `api/report.ts` 增加：
  - `exportReport(id, { format, options }) -> { taskId, status }`
  - `getExportTask(id, taskId) -> ExportTask`
  - `createShare(id, { permission, password }) -> ShareSettings`
  - `updateShare(id, payload)`
  - `deleteShare(id)`
  - `getShare(token, password?) -> ShareRender`
  - `listShareLogs(id, page, size)`
- `request.ts` 增加无 401 重定向的 `publicGet`（供分享页使用）；不要复用登录拦截器。

### 11.2 ExportPanel

- 新增 `reportId` prop 与 `beforeExport: () => Promise<boolean>` prop（页面传 `saveNow`）。
- 点击“导出”先 `await beforeExport()`；失败则中止并提示先解决保存失败。然后对选中的 PDF/PPT/Excel 各创建一个任务；“在线链接”只提示用分享按钮。
- 任务进度列表：格式、进度条、状态；完成后自动 `window.open(downloadUrl)`；失败 toast。
- WebSocket `/ws/report-export?token=...`：连接、自动重连、按 taskId 过滤、卸载关闭；同时每 3 秒轮询 `getExportTask` 兜底，任务结束后停止。
- 分享按钮 emit `share`，由页面打开 `ShareDialog`。
- 保留品牌色/Logo URL/上传预览；Logo 上传仍只本地预览。

### 11.3 ShareDialog（新增）

- 创建/更新/关闭分享；权限固定 `view`；密码输入（可选）；显示分享 URL + 复制按钮。
- 显示访问日志最近 10 条（IP、时间、referer、状态）。
- 关闭分享需确认。

### 11.4 ShareView

- 路由 `/share/:token`，`meta: { layout:'public' }`，无需登录。
- `App.vue` 支持 public layout：`layout==='public'` 直接渲染 `<RouterView />`，不套 MainLayout。
- 加载 `getShare(token, password?)`；7009 弹密码框；7008/7010 显示错误/重试。
- 只读渲染：A4 白纸，按 `blocks` 顺序用 `BlockRenderer`，`editable=false`、`useDemoData=false`、`showLogo/showDataSources` 来自 settings；`showCharts=false` 时过滤图表 block；子 block 也必须透传 `useDemoData=false`，否则会显示示例分数/画像。
- 顶部水印“由 MarketAI 生成”；不显示编辑操作、导出、导航。
- 移动端自然只读。

### 11.5 路由

- `/share/:token` 放在 catch-all 前；无 `requiresAuth`。
- App.vue 仅增加 public 分支，不影响 auth/MainLayout。

## 12. 安全与合规

- 公开分享不返回 `userId`、token、密码哈希；只返回渲染所需字段。
- 分享 token 256-bit 随机；密码 BCrypt；失败尝试限流。
- 下载 token 256-bit 随机，7 天过期；文件路径不暴露。
- 导出/分享创建仅报告所有者；访问日志接口仅所有者。
- 富文本 PDF/PPT 渲染前 Jsoup 白名单清洗；分享页 TipTap 渲染，不用 `v-html`。
- 远程 Logo URL 在服务端导出时跳过，避免 SSRF；分享页客户端可显示。
- 导出任务文件名/路径服务端生成，不直接拼接用户输入。
- 公开接口放行仅 `/api/v2/share/**` 与 `/api/v2/reports/exports/*/download`；其余保持认证。下载 token 是 7 天 bearers，不能用于其他接口。

## 13. 测试

- `ShareLinkServiceTest`：创建 token、密码 BCrypt、重复创建、更新/清除密码、删除、权限非 view 拒绝、token 冲突重试、归档拒绝分享（mock）。
- `ReportRenderServiceTest`：各 block 类型从 mock 数据源生成 **前端契约** 的 data（persona age/tags、pain severity 1-5、opportunity impact/effort、table config.columns）；无数据为空；showCharts/showLogo/showDataSources 过滤；`useDemoData` 不在后端。
- `ReportExportServiceTest`：任务 pending→running→completed/failed、快照不随报告更新、状态查询、下载 token 可重复使用但过期拒绝、只允许所有者；归档可导出、不可分享。
- `ReportExporterSampleTest`（`@Tag("export")`）：
  - 构造一份含 cover/trend_chart/table/rich_text 的 `ReportRenderVO`；
  - 实际生成 PDF/PPT/Excel 到 `target/export-samples`；
  - 断言 PDF 以 `%PDF` 开头且 >1KB；PPTX/XLSX 为 zip 且包含预期 part；XLSX 用 POI 读回概览标题。
  - 字体从 `marketai.export.font-path` 或 `C:/Windows/Fonts/simhei.ttf` 解析；缺失时 `Assumptions.assumeTrue` 跳过，并打印原因（不伪造成功）。
- `SharePublicControllerTest`：公开读取密码/无密码、错误码、限流（如可 mock）；未知 token 不写 access log；`password_required` 不计入错误次数；错误密码计数、成功清零。
- `ShareAccessLogTest`：所有者可分页查看；非所有者 7002；IP/UA/referer 截断。
- 前端无测试框架，验证 `npm run build` + 手工 smoke。

## 14. 部署与迁移

- 已有库手动执行 `db/migrations/2026-12-04-report-export-share.sql`。
- Docker：
  - backend 使用命名卷 `export_data:/app/exports` 持久化导出文件（刻意不用宿主机 bind mount，避免目录属主导致非 root 用户写入失败），env `MARKETAI_EXPORT_STORAGE_DIR=/app/exports`；镜像构建时由 root 创建 `/app/exports` 并 chown 给 `marketai`；
  - 字体文件随 jar 打包（`resources/fonts`），无需系统字体；若改为外部字体，设置 `MARKETAI_EXPORT_FONT_PATH`。
- Nginx `/api/` 与 `/ws/` 已代理（含 WebSocket Upgrade）；下载走同一路径；`client_max_body_size` 与超时保持现有 12m/300s。后端 8080 不应直接暴露，分享限流依赖可信代理写入的 `X-Real-IP`。
- 文档更新：`docs/03-api-design.md`、`docs/02-database-schema.md`、`CLAUDE.md`、部署说明。
- 环境变量：`MARKETAI_EXPORT_STORAGE_DIR`、`MARKETAI_EXPORT_RETENTION_DAYS`、`MARKETAI_EXPORT_FONT_PATH`、`MARKETAI_EXPORT_FONT_FAMILY`、`MARKETAI_SHARE_BASE_URL`、`MARKETAI_SHARE_PASSWORD_MAX_ATTEMPTS`、`MARKETAI_SHARE_PASSWORD_WINDOW_MINUTES`。

## 15. 风险与后续

- **PPT 原生图表**：POI API 复杂；先实现 line/bar/pie/radar，失败回退 PNG。若某类型不支持，记录并回退。
- **字体**：必须随包提供 OFL 中文字体 TTF；缺失时导出失败，不生成乱码。
- **真实数据为空**：导出/分享显示“暂无数据”，不伪造；后续可补 AI 生成数据。
- **异步任务**：文件清理、下载 token 过期、服务重启后 pending/running 任务处理（启动时标记 failed 或重新入队）；本阶段启动时将未完成任务标记 failed，用户重新导出。
- **导出快照**：POST 时快照报告内容；导出期间再次编辑不会改变正在生成的文件；前端必须先 `saveNow()`。
- **下载链接**：7 天内可重复下载的不可猜 bearer URL，不是一次性消费；文件 7 天后物理删除。
- **分享权限**：仅 view；comment/edit 后续需要评论表和公开写接口。
- **访问日志隐私**：IP/UA 仅所有者可见；保留 90 天（可后续加清理任务）。
- **图表视觉**：JFreeChart 与 ECharts 有差异；如需一致，后续评估 ECharts SSR。
