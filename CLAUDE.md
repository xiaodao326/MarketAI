# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 项目概览

MarketAI 是 AI 驱动的市场需求分析平台（LLM 生成市场洞察、用户画像、竞品分析）。仓库是前后端分离的 monorepo：

- `frontend/` — Vue 3 + TypeScript + Vite 5 + Tailwind 3 + Pinia；Element Plus 按需自动引入
- `backend/` — Spring Boot 3.2.3 + Java 21 + MyBatis-Plus 3.5.5 + Spring Security (JWT)
- `docker/` — 本地基础设施与生产编排
- `docs/` — 架构 / 数据库 / API / Prompt / 部署 / 排障文档（部分内容已过时，见文末）

当前代码已包含 Phase 1（`/api/v1` 基础能力）、Phase 2/2.1/2.2（多数据源、真实连接器、数据源管理页）、Phase 3（报告/导出/分享）与团队协作。`/api/v2` 用于数据源、报告导出/分享与团队接口；新增同类能力时先复用现有模块，不要假设未在 `pom.xml` / `package.json` 中声明的依赖可用。

## 常用命令

### 本地基础设施

```bash
cp docker/.env.example docker/.env                      # 至少填写 DEEPSEEK_API_KEY
docker compose -f docker/docker-compose.dev.yml up -d   # MySQL 3306 + Redis 6379
```

### 后端

```bash
cd backend
mvn spring-boot:run                                       # 8080，Swagger: /swagger-ui.html
mvn test                                                  # 全部单元测试
mvn test -Dtest=ProjectServiceTest                        # 单个测试类
mvn test -Dtest=ProjectServiceTest#shouldCreateProject    # 单个测试方法
mvn package                                               # 打包（会跑测试）
mvn verify                                                # README 约定的提交前检查
```

项目没有 Maven Wrapper，使用系统 `mvn`（3.9+）。

### 前端

```bash
cd frontend
npm install
npm run dev        # 5173，/api 代理到 localhost:8080
npm run lint       # eslint --fix（会直接修改文件）
npm run format     # prettier
npm run build      # vue-tsc 类型检查 + vite build；类型错误会阻断构建
```

前端没有测试脚本或测试框架。

### 生产部署

```bash
docker compose -f docker/docker-compose.yml up -d   # 前端 80 / 后端 8080 / MySQL 宿主 13306
```

## 后端架构（`backend/src/main/java/com/marketai/backend`）

分层：`controller` → `service`(+`impl`) → `mapper`(MyBatis-Plus)；`entity` 是数据库映射，`dto` 是请求体，`vo` 是响应体。AI 相关逻辑集中在 `ai/`（`llm`、`insight`、`persona`、`competitor`、`datasource`）。

### 统一响应与错误码

- 所有接口返回 `Result<T>`：成功时 **`code=0`**（不是 200），另有 `message`、`data`。
- 业务异常由 `GlobalExceptionHandler` 转成 HTTP 200 + 非 0 `code`；只有 Spring Security 的未认证/无权限会走真正的 HTTP 401/403。
- `ResultCode` 按模块分段：1xxx 认证、2xxx 项目、3xxx 洞察、4xxx 画像、5xxx 竞品、6xxx 数据源、7xxx 报告（含批注 7015–7019）、8xxx 团队协作与看板；通用码 400/401/403/404/429/500。
- 新增业务错误应加到 `ResultCode`，通过 `BusinessException` 抛出，不要在 Controller 里手拼错误响应。

### 认证

- `JwtAuthenticationFilter`：校验 `Authorization: Bearer <token>`，签名通过后还要与 Redis `token:{userId}` 中的 token 比对（支持主动失效），再从 DB 加载 `User` 作为 Principal。
- Controller 用 `@AuthenticationPrincipal User user` 取当前用户；团队化后资源和角色校验统一交给 `TeamAccessService`，不要再用项目/报告 `userId` 做归属判断。
- 放行路径见 `SecurityConfig`：`/api/v1/auth/register|login`、Swagger、`/actuator/**`。
- `/api/v1/llm/**` 中的写操作额外校验 `marketai.admin.emails` 管理员邮箱。

### LLM 调用层（`ai/llm`）

- `LLMProvider` 是统一策略接口（`chat` / `chatStructured` / `healthCheck`）；`DeepSeekProvider`、`QwenProvider`、`GLMProvider` 是 `@Component` 实现。
- `LLMFactory` 自动收集所有 Provider（以 `getName()` 为 key），按 `marketai.ai.provider` 选择，并支持 `POST /api/v1/llm/switch` 运行时切换。**新增模型只需新增一个实现类，不需要改 Factory。**
- Prompt 是独立资源：`src/main/resources/prompts/*.txt`，用 `PromptTemplate.load(name).render(Map)` 填充 `{{variable}}`。Prompt 变更属于产品资产，改这些文件而不是硬编码到 Service。
- Provider 通过 OkHttp 调用 HTTP API，`429`/`402` 分别映射为 `TooManyRequestsException`/`InsufficientBalanceException`；网络错误按指数退避重试。
- 分析器（`InsightAnalyzer`、`PersonaGenerator`、`CompetitorAnalyzer`）负责：拼 Prompt、开启 JSON Mode、解析并校验结构化结果、失败重试。
- `RateLimiter`（Redis + Lua，按用户每分钟 10 次）和 `TokenUsageTracker` 目前只在 `/api/v1/llm/chat`、`/usage` 中接入。

### 异步任务模式（三个 AI 功能共用的核心模式）

洞察、画像、竞品都采用同一套「Redis 队列 + 定时消费者 + DB 任务状态」：

1. `POST` 创建 `analysis_tasks` 行（`status=pending`），校验项目归属和每用户最多 3 个活跃任务，然后把 `taskId` 推入 Redis List（`queue:insight_tasks` / `queue:persona_tasks` / `queue:competitor_tasks`）。
2. 每类任务各有一个 `*TaskConsumer`，`@Scheduled(fixedDelay = 5_000)` 每次最多弹出 3 个任务，用**虚拟线程**并行执行对应 `service.processTask(taskId)`。
3. `processTask` 从 DB 重新加载任务（队列只存 ID，避免脏数据），置 `running` 并推进 `progress`，写报告/画像/竞品结果表，最后置 `completed` + `resultId`；异常则置 `failed` + `errorMessage`。
4. 前端 `GET .../tasks/{taskId}` 轮询，完成后用 `resultId` 拉取完整结果。

新增同类异步功能时沿用这套结构，不要引入新的任务框架。

### 数据采集与仪表盘

- `DataSourceConnector` 是数据源接口：`BaiduIndexConnector` 使用真实百度指数接口（需要用户提交 `BDUSS` Cookie 与 `Cipher-Text`，无凭据时返回空结果，**不再生成 Mock**）；`WeiboHotConnector` 通过 Hutool HTTP 拉取 GitHub 上的微博热搜每日快照。接口还提供 `fetch(..., config)` / `healthCheck(config)` 重载，每次调用传入有效配置，连接器本身保持无状态单例。
- `CollectorScheduler` 每 60 秒检查 `enabled=true` 的源，按 `last_sync_at + 有效间隔` 判断是否到期并触发采集；有效间隔随连续失败档位降频（上限 24 小时），健康检查每 5 分钟。`CollectorService` 对**所有非归档项目（status 0/1）**逐项目采集，把 `TrendDataPoint` 推入 `queue:trend_data`；草稿项目也采集，否则新建项目在无发布入口时永远没有数据。
- 项目创建后 `ProjectServiceImpl` 发布 `ProjectCreatedEvent`，`ProjectCollectionListener` 用虚拟线程异步调用 `collectForProject`，立即为新项目触发一次全数据源采集，不必等待数据源的下一个调度周期。
- `CollectorQueue` 每 30 秒批量出队最多 100 条，调用 `TrendDataMapper.insertIgnoreBatch` 幂等写入（唯一索引 `uk_trend_data`）；落库后按受影响 projectId 删除 `dashboard:{projectId}:*` 缓存，避免新数据被旧的空结果缓存挡住。
- `DashboardService` 用 `resources/mapper/*.xml` 中的聚合 SQL 计算指标/趋势/排名，结果缓存 Redis 10 分钟；`AnomalyDetector` 用纯规则（2 倍均值、连续下跌、突破峰值）产出异动。仪表盘在无任何非零趋势数据时展示“数据采集中”提示。
- 趋势仪表盘当前**暂时下线**：`frontend/src/config/features.ts` 的 `trendDashboard=false` 会隐藏侧栏与项目功能卡、登录页特性，并拦截 `/projects/:id/dashboard` 直达；恢复时改为 `true`。后端接口与采集仍保留。
- 洞察分析器会把近 30 天趋势摘要拼进 Prompt，因此「先采集、后洞察」的数据链路是真实的。

### 多数据源管理（Phase 2）

- 三张表分工：`data_sources` 存全局数据源配置（编码、分类、启用、基础同步间隔、AES 加密后的 `config`、健康状态）；`data_source_user_config` 存用户级开关与 `custom_config`；`data_sync_logs` 每次同步写一条完整日志（`sync_type`、`status`、条数、耗时、失败原因）。
- 定时/手动采集按**项目所属团队 owner**（`teams.owner_user_id`）解析用户配置：有效启用 = 全局启用且该 owner 未配置或配置为启用；有效配置 = 解密后的全局 `config` 浅合并 owner 的 `custom_config`（用户值覆盖同名键），无用户行时回退全局。不再使用项目创建者，创建者被移出团队后采集仍继续。
- `CollectorScheduler` 不再用 cron，而是 `@Scheduled(fixedDelay = 60_000)` 每 60 秒 tick，按 `last_sync_at + 有效间隔` 判断到期；`HealthChecker` 每 5 分钟检查一次，连续失败自动降频（`sync_interval_hours × 2^档位`，24 小时封顶，不修改数据库值），恢复后自动回到基础间隔。
- 敏感配置用 AES-256-GCM 加密（密文 `enc:v1:` 前缀），密钥来自环境变量 `DATASOURCE_ENCRYPTION_KEY`（Base64 编码 32 字节；prod 缺失则启动失败，非 prod 使用开发密钥并 WARN），接口返回一律脱敏。
- 新增数据源只需实现 `DataSourceConnector`（`getSourceName()` + `fetch(...)` / `healthCheck(...)`），`DataSourceRegistry` 会自动收集连接器并按 `application.yml` 的 `marketai.datasource.sources` 补齐缺失行，无需改注册中心或 Factory。

### 真实数据源（Phase 2.1）

- 真实连接器：`WeiboHotConnector`（`https://weibo.com/ajax/side/hotSearch`）、`ZhihuTrendConnector`（知乎热榜 API）、`AppStoreReviewConnector`（iTunes RSS，按 `Project.competitorApps` 的 `appId` 抓取，情感分走 `SentimentAnalyzer`）、`BaiduIndexConnector`（真实百度指数，需 `BDUSS` Cookie + `Cipher-Text`）；`CustomUploadConnector` 只用于注册 `custom_upload`（`fetchForProject` 返回空，实际导入走上传服务）。
- `DataSourceConnector.fetchForProject(project, start, end, config)` 是采集入口：默认逐关键词调用 `fetch`；微博/知乎覆盖为每个项目只请求一次热榜后在内存匹配全部关键词；App Store 按竞品 app 逐个抓取。`CollectorService` 逐项目调用它，单个项目失败不影响其他项目。
- `base_url` 配置统一是 origin（`scheme://host`）。HTTP 走 `ai/datasource/util/HttpUtils`（OkHttp，10s/15s 超时，网络/5xx/429 指数退避重试）；每个逻辑请求前经 `SourceRateLimiter` 按 config 的 `rate_limit_per_minute` 限流，并用 `RobotsTxtChecker` 检查 `respect_robots_txt`（默认 true）。微博/知乎 robots 禁止热榜路径时连接器返回空、健康检查为不健康，这是预期合规行为；不要为了让集成测试“变绿”而关闭它。
- 自定义上传：`CustomFileParser` 策略（`CsvFileParser` / `ExcelFileParser` / `JsonFileParser`）解析 CSV/Excel/JSON，`CustomDataSourceServiceImpl` 校验列映射、数值与日期后，以 `source=custom_upload`、`metric_type=custom_metric` 批量 `insertIgnoreBatch`。依赖 Apache POI 5.2.5 与 opencsv 5.9；文件 ≤10MB、≤50,000 行；接口为 `/api/v2/datasources/custom/parse|upload`。
- 真实网络集成测试位于 `src/test/java/com/marketai/backend/ai/datasource/integration/`，标注 `@Tag("integration")`，默认 `mvn test` 排除；手动运行 `cd backend && mvn test -Pintegration -Dtest='*IntegrationTest'`（会真实访问公网，robots/403/空数据都是可能结果）。
- NewsNow 热榜聚合（2026-12-05）：`NewsNowHotListConnector` 访问独立 sidecar `GET http://newsnow:4444/api/s?id=weibo|zhihu|baidu`，每个项目只请求每个平台一次，再按关键词匹配标题/摘要/热度文案，写入 `source=newsnow`、`metric_type=social_mentions|social_rank`（`confidence=0.80`，`raw_data` 保存命中标题/链接/平台/排名）。仪表盘的「社媒讨论」跨来源聚合所有 `social_mentions`。`docker compose` 已包含 `newsnow` 服务（dev 暴露 4444，生产仅内网），`MARKETAI_NEWSNOW_BASE_URL` 可覆盖 config 的 `base_url`；已有库执行 `db/migrations/2026-12-05-newsnow-source.sql`。
- 百度指数真实数据（2026-12-05）：`BaiduIndexConnector` 走 `SearchApi/index → Interface/ptbk → 码表解密`；凭据来自用户级数据源配置的 `baidu_cookie_secret`（BDUSS）与 `baidu_cipher_token`（Cipher-Text），由 `ConfigCryptoService` AES 加密、接口只回显脱敏值。采集按团队 owner 解析配置；前端仪表盘 `BaiduCredentialCard` 引导所有者粘贴并测试。`POST /api/v2/datasources/{code}/my/test` 校验当前用户凭据；无凭据/过期返回空降级，**不再生成模拟数据**。已有库执行 `db/migrations/2026-12-05-baidu-real-index.sql` 清理历史 Mock 行，清理后需刷新/等待仪表盘 10 分钟缓存过期。
- 已有数据库升级到 Phase 2.1 时必须手动执行 `db/migrations/2026-12-02-real-connectors.sql`（新增 `projects.competitor_apps`、修正 weibo `base_url`）；生产环境关闭了 `spring.sql.init`，脚本幂等可重复执行。

### 数据源管理页（Phase 2.2）

- `/settings/datasources` 是**管理员专属**页面（路由 `meta.requiresAdmin`，侧边栏仅 `userStore.isAdmin` 显示）。`isAdmin` 由后端 `AdminChecker` 判定并随登录/`/me` 下发；路由守卫在 token 存在但 `userInfo` 缺少 `isAdmin` 时先 `ensureUserInfo()` 再判断，避免刷新后被误重定向。
- `GET /api/v2/datasources`、`GET /api/v2/datasources/stats`、配置/测试/启停均为管理员接口；`GET /my` 仍为登录用户；`GET /sync-logs` 管理员看全部、普通用户只看自己项目。前端 v2 请求通过 `request.ts` 导出的 `v2get/v2post/v2put/v2upload`（内部 `createClient('/api/v2')`，不单独导出）发起，不复用 v1 路径。
- 实时日志：后端 `/ws/sync-logs` 只向 `isAdmin=true` 的会话推送 `SyncLogMessage`（`SyncLogger` 落库后发布 `SyncLogCreatedEvent`，失败不影响采集）；前端用 `@vueuse/core` 的 `useWebSocket` 连接并自动重连，Vite `/ws` 与 Nginx `/ws/` 需转发 Upgrade。
- `syncIntervalHours=0` 表示**仅手动**：调度器跳过 0，但 `enabled` 仍为 true，手动同步接口可用；合法范围 0–168。
- 自定义上传成功后由 `CustomDataSourceServiceImpl` 调用 `SyncLogger` 写一条 `sync_type=manual`、`source=custom_upload`、`recordsCount=importedRows` 的日志（success/partial/failed），因此会计入今日数据量、统计和实时日志。上传向导只加载当前管理员自己的非归档项目（`status != 2`）。

### 报告模块（Phase 3）

- 四张表分工：`reports` 存报告正文（blocks/封面/设置/分享字段）、`report_versions` 存版本快照、`report_schedules` 存定时生成配置、`report_templates` 存**系统级**模板（无 `user_id`）。接口在 `/api/v1/reports` 与 `/api/v1/report-templates`。
- `blocks`、`cover_config`、`settings`、`default_blocks` 在实体里都是 `String`，统一经 `service/report/ReportBlockValidator` 用 Jackson 解析、校验、序列化；不要改成 TypeHandler。对外 VO 返回结构化对象/数组。
- blocks 限制：最多 200 个、序列化后 ≤ 1 MiB、13 种 type（`cover,score,trend_chart,bar_chart,pie_chart,radar,table,persona,pain_points,opportunity_grid,ai_insight,rich_text,page_break`）；`id`/`order` 在报告内唯一，`config`/`data` 为 null 时归一化为 `{}`。**不校验各 type 的 config 内部结构。**
- 报告按 `team_id` 隔离（`user_id` 仅保留创建者审计）：创建时校验项目属于当前团队且角色 ≥ editor；详情/列表 viewer，更新/归档 editor。删除是归档 `status=archived`（幂等、不物理删除）；列表默认排除 archived，显式传 `status` 才按该状态过滤。
- `version` 每次 PUT 成功 +1，归档不变；没有乐观锁，并发更新最后写入者获胜。更新语义：缺省/null 不修改，`templateCode`/`description` 空字符串清空，`blocks` 传 `[]` 清空，`coverConfig`/`settings` 整体替换，`projectId` 不可修改。
- 模板全局可读、仅有管理员可写（`AdminChecker`）；内置模板 `full_analysis`、`investor_brief`、`competitor_quickview` 可改不可删；被任一报告引用的模板不可删。`share_password` 哈希永不返回，只返回 `hasSharePassword`。
- 版本/定时**没有独立 HTTP 接口**（版本快照由批注「应用 AI 建议」写入，`changed_by=ai`）；分享已由 `/api/v2/reports/{id}/share` 管理。
- 已有数据库必须手动执行 `db/migrations/2026-12-03-report-system.sql`（四张表 + 内置模板种子，幂等）；全新环境由 `db/init.sql` 建表。

### 报告导出与分享（Phase 3）

- 导出与分享共用 `service/export/ReportRenderService`（+`ReportDataResolver`）：按 block type 从项目真实数据解析 `blocks[].data`，按 `settings.showCharts/showLogo/showDataSources` 过滤；编辑模式不经过它。分享页与导出都不得使用前端示例数据。
- 导出是**独立的全异步模式，不是 Redis 队列**：`ReportExportService.start` 校验报告归属与格式，POST 时把报告快照写入 `report_export_tasks.report_snapshot` 与 `options`，再提交 `reportExportExecutor`（虚拟线程）执行；状态 `pending/running/completed/failed`，`progress` 持续落库。服务启动时把内存中无法继续的 pending/running 任务标记 failed；每天 03:00 清理过期任务与文件。新增格式只需实现 `ReportExporter`（`format/extension/export`），Spring 自动收集。
- 三种导出器：PDF（OpenHTMLToPDF + Thymeleaf + JFreeChart PNG）、PPT（POI XSLF，原生图表失败回退 PNG）、Excel（POI XSSF，概览/趋势/表格/画像，可选原始数据）。PDF 与图表共用 jar 内 `fonts/NotoSansSC-Regular.ttf`（SIL OFL），`ReportFontProvider` 优先 classpath，再读配置路径；字体缺失时导出失败，不生成乱码。
- 文件保存为 `{storageDir}/{taskId}.{ext}`，默认 `storageDir=/tmp/marketai-exports`；下载接口 `GET /api/v2/reports/exports/{downloadToken}/download` 公开，token 为 256-bit 随机值、7 天有效、**可重复下载（非一次性）**；中文文件名按 RFC 5987 编码。
- 进度 WebSocket：`/ws/report-export?token=<JWT>`，握手复用 `WebSocketAuthInterceptor`；`ReportExportWebSocketHandler` 监听 `ReportExportProgressEvent`，只推送给任务所有者。前端 `composables/useReportExport.ts` 用 WS + 每 3 秒轮询状态兜底，完成后自动下载并停止轮询。
- 分享：`service/export/ShareLinkService` 管理 `reports.share_token/share_password/share_permission`，本阶段仅 `view`；token 43 字符，密码 BCrypt（trim 后 4–64）。公开 `GET /api/v2/share/{token}` 返回 `ShareRenderVO`（不含 `userId`、token、密码哈希），密码经 `X-Share-Password` 传入；错误码 7008/7009/7010，未知或已关闭 token 不写日志。密码失败按 Redis `share:pwd:{token}:{ip}` 限流（默认 15 分钟 10 次）；访问日志写入 `report_share_access_logs`，所有者可分页查看；归档报告会清空分享设置，旧链接返回 7008。
- 客户端 IP 解析：`SharePublicController.resolveIp` 优先 `X-Real-IP`，其次 `X-Forwarded-For` 最后一跳（可信代理追加），最后 `remoteAddr`，并截断 45 字符。不要改回“XFF 首个值”，首值可被客户端伪造从而绕过密码限流。
- 公开路由仅 `SecurityConfig` 中的 `/api/v2/share/**`、`/api/v2/reports/exports/*/download` 与 `/ws/**`；其余仍需认证。
- 前端：`components/reports/ExportPanel.vue` 导出前先 `saveNow()`；`ShareDialog.vue` 管理链接/密码/关闭并显示最近访问日志；`/share/:token` 为公开路由（`layout: 'public'`），`ShareView.vue` 只读渲染并传 `useDemoData=false`，按 `showCharts` 过滤图表。导出/分享管理用 `v2post/v2put/v2del/v2get`，公开分享用 `request.ts` 的 `publicGet`（不触发登录跳转）。
- 配置默认值在 `ReportExportProperties` / `ShareLinkProperties`（`application.yml` 未写这些节点），实际环境变量为 `MARKETAI_EXPORT_STORAGE_DIR`、`MARKETAI_EXPORT_RETENTION_DAYS`、`MARKETAI_EXPORT_FONT_PATH`、`MARKETAI_EXPORT_FONT_FAMILY`、`MARKETAI_SHARE_BASE_URL`、`MARKETAI_SHARE_PASSWORD_MAX_ATTEMPTS`、`MARKETAI_SHARE_PASSWORD_WINDOW_MINUTES`；生产 compose 用命名卷 `export_data` 挂到容器 `/app/exports`（Dockerfile 已创建目录并 chown 给 `marketai`，不要改回宿主机 bind mount）。不要写成 `REPORT_EXPORT_*` / `SHARE_BASE_URL`（不会绑定）。
- 已有数据库必须手动执行 `db/migrations/2026-12-04-report-export-share.sql`（新增导出任务与分享访问日志两张表，幂等）。

### 团队协作（2026-12-04）

- 三张表：`teams`（owner、plan、brand_config）、`team_members`（`role=admin/editor/viewer`，`status=active/invited/removed`，`(team_id,user_id)` 唯一）、`team_invitations`（邮箱邀请，43 字符 token，7 天有效，`pending/accepted/expired/revoked`）。`projects` / `reports` 的 `team_id` 是唯一归属；`user_id` 仅保留为创建者审计。
- 团队上下文：`TeamSecurityFilter` 位于 `JwtAuthenticationFilter` 之后，解析顺序 `X-Team-Id` → Redis `active_team:{userId}` → 用户首个 active 团队；Header 存在但不是 active 成员时**不回退**，直接 8002。`/api/v2/teams/{id}/**` 按路径 teamId 校验成员。团队失败统一 HTTP 200 + `Result.fail(8xxx)`，不要写真实 403（前端会当登录失效清 token）。
- `TeamContextHolder`（ThreadLocal）保存 `{userId, teamId, role}`，Filter `finally` 清理；`TeamAccessService.requireProject/requireReport/requireTeamRole` 是 Service 层第二道防线；Controller 用 `@RequireRole(Role.ADMIN/EDITOR)` 表达入口权限。项目不存在 2001、报告不存在 7001；跨团队资源统一 8002；角色不足 8004；无团队上下文 8010。
- 角色能力：viewer 只读 + 导出 + 查看分享访问日志；editor 可创建/编辑项目、关键词、报告、AI 任务、自定义上传、手动采集、管理分享；admin 额外可归档项目、管理团队/成员/邀请。`owner_user_id` 始终 admin，不可降级/移除/退出（8005/8012）；非 owner 的 admin 不能操作其他 admin。
- 默认团队：注册时 `AuthServiceImpl` 调用 `ensureDefaultTeam`；`GET /api/v2/teams` 也兜底调用，历史用户无需手工迁移。团队名 `{昵称或邮箱}的团队`，创建者 owner/admin active，并写 Redis 激活团队。
- 8xxx 错误码：8001 团队不存在、8002 无权访问、8003 成员不存在、8004 角色不足、8005 owner 不能退出、8006–8009 邀请不存在/过期/邮箱不匹配/已使用、8010 请先选择团队、8011 已是成员、8012 owner 不可修改、8013 请使用退出接口。
- 数据源边界：`/api/v2/datasources` 全局管理、`/my`、`/stats`、无 `projectId` 的 `sync-logs` 保持全局/用户语义；`/custom/parse|upload`、带 `projectId` 的 `sync`/`sync-logs`、`/api/v1/datasource/collect/{projectId}` 纳入团队过滤并校验 editor/viewer。全局管理员（`marketai.admin.emails`）不等于团队 admin。
- 采集：`CollectorService` / `DataSourceManagementService` 按项目所属团队 owner 解析数据源配置；项目级 WebSocket 进度按 `teamId` 推送给 active 成员；源级聚合事件仍广播。
- 前端：`stores/team.ts` 持久化 `marketai_team` / `marketai_team_id`，`request.ts` 给所有 v1/v2 请求附加 `X-Team-Id`；`/team/settings` 与 `/invitation/accept` 路由；切换团队先 confirm，调用 `/switch` 后若在 `/projects/:id` 或 `/reports/:id` 跳 `/dashboard`，否则 `window.location.reload()`（URL 不变）。请求返回 8002/8010 时清团队 localStorage 并回工作台。
- 邀请配置：`TeamProperties` 默认值，环境变量为 `MARKETAI_TEAM_INVITE_BASE_URL`、`MARKETAI_TEAM_INVITATION_EXPIRY_DAYS`、`MARKETAI_TEAM_FROM_ADDRESS`；SMTP 走标准 `SPRING_MAIL_*`，未配置时 `InvitationMailService` 只记日志、不阻塞邀请。
- 已有库必须先执行 `db/migrations/2026-12-04-team-collaboration.sql`（顺序：建表 → nullable team_id → 默认团队/回填 → NOT NULL → 索引外键；幂等）。`alert_rules` 表不存在，本阶段不创建；品牌配置只存不用；团队删除/所有权转让、viewer 评论未实现。

### 团队看板（2026-12-05）

- 三张表：`board_tasks`（`team_id` + `project_id` 归属，四状态 `todo/in_progress/review/done`，分类/优先级/负责人/截止日期/position/AI 辅助标记/关联报告·画像·竞品/父子任务）、`board_comments`（Markdown 原文，`mentioned_users` JSON 数组）、`activity_logs`（`actor_type=user/ai/system`、`action`、`entity_type/entity_id`、JSON `metadata`）。代码集中在 `com.marketai.backend.board`（controller/dto/vo/entity/mapper/service/event/listener/ws）。
- 8 个接口：`GET|POST /api/v2/board/tasks`、`PUT|DELETE /api/v2/board/tasks/{id}`、`PUT /api/v2/board/tasks/{id}/move`、`GET|POST /api/v2/board/tasks/{id}/comments`、`GET /api/v2/activities`。全部返回 `Result<T>`；成功 `code=0`，业务失败仍是 HTTP 200 + 8xxx（不要写真实 403）。
- 权限：查看任务/评论/活动流至少 viewer；创建/更新/移动/删除任务、发表评论至少 editor。任务与项目必须属于当前团队；`assigneeId` 必须是团队 active 成员；关联报告需同团队、关联画像/竞品需属于该项目；父任务必须同项目且只允许一层。错误码 `8014 BOARD_TASK_NOT_FOUND`、`8015 BOARD_TASK_CONFLICT`（move 的 `oldStatus/oldPosition` 与库中值不一致）。
- position 策略：新建任务为同列 `max(position)+1000`（空列 1000）；移动插入中间取前后邻任务 position 的中值；整数间隙耗尽（中值不再大于前值）时在同一事务内把目标列按 1000 步长重排，并返回 `rebalanced=true`，前端静默重拉。排序统一 `position ASC, id ASC`。
- WebSocket：`/ws/board/{projectId}?token=<JWT>`（`WebSocketConfig` 注册，`BoardHandshakeInterceptor` 复用 `WebSocketAuthInterceptor` 的 userId 并校验项目所属团队的 active 成员）。消息类型共 6 种：`task_created`、`task_updated`、`task_moved`、`task_deleted`、`comment_added`、`mention`。普通消息结构为 `{type, actorId, data, activity, timestamp}`，其中 `activity` 是附带的活动流条目字段（不是独立消息类型）；`mention` 为 `{type, actorId, data, timestamp}` 的定向消息。广播前重新查询团队 active 成员，`mention` 只推送给被提及者。前端 `composables/useBoard.ts` 用 `useWebSocket` 自动重连，按 `actorId === 当前用户` 忽略自己触发的任务事件。
- @ 提及是轻量通知：不建通知表/通知中心，实时提示走 WebSocket `mention`，留痕写入 `activity_logs`（`action=mentioned`）。评论 Markdown 由 `marked` 解析后必须经 `dompurify` 净化再 `v-html`，禁止直接渲染。
- 活动写入：Service 发布 `BoardActivityEvent`，`BoardActivityListener` 用 `@TransactionalEventListener(AFTER_COMMIT)` + `@Async("boardAsyncExecutor")` 异步落库并广播，失败只记日志、不影响业务请求。
- 前端：路由 `/projects/:id/board`，页面 `views/board/BoardView.vue` + `components/board/*`；lg（≥1024px）显示四列，移动端只显示当前状态列 + 底部状态 tab 且禁用拖拽（改状态走详情抽屉），详情抽屉移动端全屏。新增依赖 `marked` + `dompurify`（已在 `package.json`）。
- 已有库必须手动执行 `db/migrations/2026-12-05-kanban-board.sql`（三张表，`CREATE TABLE IF NOT EXISTS` 幂等）；全新环境由 `db/init.sql` 建表。

### 报告批注（2026-12-05）

- 两张表：`annotations`（`report_id` + `block_id`、JSON `selection`、`highlight_type=discussion/info`、`status=open/resolved/converted_to_task`、`resolved_by_user_id/resolved_at`）、`annotation_comments`（Markdown 原文、`mentioned_users` JSON 数组、`is_ai_generated`）。代码集中在 `com.marketai.backend.annotation`（controller/dto/vo/entity/mapper/service/event/listener/ws/support）。
- 11 个接口（`/api/v2`）：`GET|POST /reports/{reportId}/annotations`、`PUT /annotations/{id}`、`POST /annotations/{id}/resolve`、`DELETE /annotations/{id}`、`POST /annotations/{id}/comments`、`PUT|DELETE /annotations/{id}/comments/{commentId}`、`POST /annotations/{id}/ai-suggest`、`POST /annotations/{id}/apply-ai-suggestion`、`POST /annotations/{id}/convert-to-task`。全部返回 `Result<T>`，成功 `code=0`，业务失败 HTTP 200 + 7xxx/8xxx。
- 权限矩阵：viewer 可查看、创建批注、发表评论；评论作者可编辑/删除自己的评论，团队 admin 可编辑/删除任意评论；editor 才能解决/重新打开、删除批注、转任务、生成/应用 AI 建议。列表一次返回批注及评论，作者/提及用户批量加载。
- 锚定策略：`selection={startOffset,endOffset,text,prefix,suffix}`，偏移是 block `textContent` 的 UTF-16 字符偏移（前端 `captureSelection` 用 TreeWalker 换算），`text` ≤2000、`prefix/suffix` ≤32。渲染时 `resolveAnchor` 先按偏移取 Range，若文本不一致则在 block 文本中搜索相同 `text`，按前后上下文匹配度与离原偏移距离评分选择候选；找不到视为 orphaned 不高亮。`blockId` 必须存在于报告 blocks，`page_break` 不可批注；不要求后端重算偏移。
- AI：评论数 ≥3 且最后一条是用户评论时自动分析共识（`AnnotationAutoAiListener`，AFTER_COMMIT + 虚拟线程）；Redis 锁 `annotation:ai:lock:{id}`（NX，5 分钟）防并发，建议缓存 `annotation:suggestion:{id}` TTL 24 小时。手动 `ai-suggest` 失败返回 7018；自动分析失败只记日志。应用仅支持 `rich_text`（`config.html` 经 Jsoup `Safelist.relaxed()` 净化）与 `ai_insight`（`config.content` 纯文本），其他类型 7019；应用时报告 `version+1`、写 `report_versions` 快照（`changed_by=ai`、`created_by_user_id=操作人`）、批注置 `resolved` 并删除缓存，整体 `@Transactional`；缓存过期/缺失返回 7017。
- WebSocket：`/ws/report-annotations/{reportId}?token=<JWT>`，`WebSocketConfig` 先 `WebSocketAuthInterceptor` 再 `AnnotationHandshakeInterceptor`（报告存在 + active 成员）；广播前重新查询团队 active 成员，查询失败 fail closed。消息信封 `{type, actorId, reportId, annotationId, data, timestamp}`，类型共 8 种：`annotation_created`、`annotation_updated`、`annotation_deleted`、`comment_added`、`comment_updated`、`comment_deleted`、`ai_comment_added`、`mention`。`mention` 只定向推送被提及用户（排除作者），是轻量在线提示，不落通知表。
- @ 提及复用抽取后的 `common.mention.MentionParser`（看板与批注共用）；`mentioned_users` 保存全部解析结果（含作者），通知列表排除作者。前端 `composables/useAnnotations.ts` 收到任意事件防抖重拉列表，`mention` 弹 toast。
- 移动端只读：`<1024px` 不显示创建浮层/操作按钮，侧栏与线程全屏，仅可查看高亮与讨论；预览模式不渲染批注层，公开分享页不加载批注。
- 错误码：7015 批注不存在、7016 批注评论不存在、7017 AI 建议不存在或已过期、7018 AI 建议生成失败、7019 该内容块不支持自动应用修改。
- 已有库必须手动执行 `db/migrations/2026-12-05-report-annotations.sql`（两张表，`CREATE TABLE IF NOT EXISTS` 幂等）；全新环境由 `db/init.sql` 建表。

### 持久化约定与坑

- MyBatis-Plus：`MyBatisPlusConfig` 只注册了分页插件；`@MapperScan` 扫描 `com.marketai.backend.mapper`。
- **JSON List 字段必须同时加 `@TableName(autoResultMap = true)` 和 `@TableField(typeHandler = JsonListTypeHandler.class)`**，否则 SELECT 会返回 null（`Project.keywords/competitors` 是范例）。
- 其他 JSON 列（`InsightReport`、`Persona`、`Competitor` 等）在实体里存 `String`，由 Service 用 `ObjectMapper` 手动解析，不要随手改成 TypeHandler。
- `application.yml` 配了 `logic-delete-field: deleted`，但**表结构和实体都没有 `deleted` 字段**，当前并未生效。项目「删除」是归档 `status=2`（`ProjectServiceImpl.softDelete`）。
- `ProjectServiceImpl` 继承 `ServiceImpl<ProjectMapper, Project>` 并使用 `save/page/baseMapper`；洞察/画像/竞品 Service 直接注入 Mapper。两种写法并存，跟随所在模块。
- 启动时 `spring.sql.init.mode: always` 执行 `classpath:db/init.sql`（`continue-on-error`）；`application-prod.yml` 关闭该行为。迁移脚本在 `resources/db/migrations/`，需要手动执行。
- 测试是纯 Mockito 单元测试（`@ExtendWith(MockitoExtension.class)`），不启动 Spring 上下文，也不需要 MySQL/Redis；`src/test/resources/application-test.yml` 的 H2 配置目前未被使用。新增测试沿用该风格。

### 配置注意

- 环境变量：`MYSQL_PASSWORD`、`REDIS_PASSWORD`、`JWT_SECRET`、`DEEPSEEK_API_KEY`、`QWEN_API_KEY`、`GLM_API_KEY`、`CORS_ALLOWED_ORIGINS`；团队协作可选 `MARKETAI_TEAM_INVITE_BASE_URL`、`MARKETAI_TEAM_INVITATION_EXPIRY_DAYS`、`MARKETAI_TEAM_FROM_ADDRESS` 与 `SPRING_MAIL_*`。
- `marketai.ai.provider` 在 `application.yml` 中写死为 `deepseek`；docker-compose 传入的 `AI_PROVIDER` 并未被读取。切换 Provider 要么改配置，要么调用管理员接口 `/api/v1/llm/switch`。
- `application.yml` 当前包含一个硬编码的 DeepSeek API Key 默认值。**不要把它复制到文档、提交信息或新文件里**；正确做法是只通过环境变量注入。
- Actuator 健康检查包含 LLM / 数据源 / Redis 自定义指标（`config/health`）。

## 前端架构（`frontend/src`）

- Vite alias：`@` → `src`。`unplugin-auto-import` 自动引入 `vue`/`vue-router` 的 API，`unplugin-vue-components` 自动注册 Element Plus 组件（声明生成在 `src/types/auto-imports.d.ts`、`components.d.ts`）——通常不需要手写 `import { ref, computed }`。
- `api/request.ts` 是唯一的 axios 封装：v1 实例 baseURL `/api/v1`、v2 实例 `/api/v2`、公开实例 `/api/v2`（不带 JWT）；自动附加 `localStorage['marketai_token']` 与 `X-Team-Id`，响应 **`code !== 0` 即 reject**，HTTP 401/403 清除 token 并跳转 `/login`，业务码 8002/8010 清团队缓存并回 `/dashboard`。业务请求一律使用导出的 `get/post/put/del`、`v2get/v2post/v2put/v2del/v2upload`、`publicGet`，不要另建 axios 实例。
- `api/*.ts` 按领域封装接口，类型在 `types/*.ts`；前后端字段需要手动保持一致（无代码生成）。
- Pinia 使用 setup store：`user`（token/userInfo 持久化到 localStorage）、`project`（当前项目 + 列表）、`team`（团队列表/当前团队/成员，持久化 `marketai_team` 与 `marketai_team_id`）、`app`。
- 路由：`meta.requiresAuth` 控制登录守卫，`meta.layout === 'auth'` 让 `App.vue` 选择 `AuthLayout`，其余使用 `MainLayout`。项目页统一挂在 `/projects/:id/{dashboard,insights,personas,competitors}`；团队设置为 `/team/settings`，公开邀请接受页 `/invitation/accept`。
- AI 异步 UI 封装在 `composables/useInsightTask.ts`、`usePersonaTask.ts`、`useCompetitorAnalysis.ts`：创建任务 → 每 2 秒轮询 → 完成后拉结果 → 120 秒超时；组件卸载时停止轮询。
- 样式：采用 lujie 风格 token — 品牌色 `brand-500=#315f92`（藏青），中性色为 stone 暖灰，画布 `#f6f3f2`，页面主标题/品牌字使用 `font-serif`（Noto Serif SC），根字号 15px，圆角 10/14px。主题定义在 `tailwind.config.js` + `assets/styles/main.css`（含 Element Plus 变量与 `darkMode: 'class'`）；通用组件在 `components/ui/`，主题切换用 `composables/useTheme.ts`。新增页面一律使用 `brand-*`/`neutral-*`/`surface` token，不要再硬编码靛紫、紫色渐变或旧 zinc 色；图表使用六色主色板（藏青/蓝/琥珀/翠绿/砖红/暖灰，可按需扩展）。
- 构建把 `vue/router/pinia`、`echarts`、`element-plus` 拆成独立 vendor chunk。

### 报告编辑器（Phase 3 前端）

- 路由：`/reports` 是报告列表（筛选/分页/新建弹窗），`/reports/:id/edit` 是三栏编辑器；两者都在 `router/index.ts` 中声明 `requiresAuth` 与 `breadcrumb`，主导航“报告”位于“项目”之后。
- 编辑器状态集中在 `composables/useReportEditor.ts`：blocks、标题、封面、设置、全局撤销/重做栈与防抖保存均由它管理；`stores/report.ts` 只存当前报告元信息与 `isDirty/isSaving/saveError/lastSavedAt`，供顶栏展示保存状态。
- 13 种 block 类型由 `components/reports/BlockRenderer.vue` 的 `componentMap` 映射到 `blocks/*` 子组件；图表类 block 共用 `ReportChart.vue`（ECharts），`getPreviewData` 在 `data` 为空时生成稳定示例数据。
- 富文本使用 TipTap（`@tiptap/vue-3` + `starter-kit`），通过 `StarterKit.configure({ undoRedo: false })` 关闭编辑器内置历史，撤销统一交给全局历史栈；正文由 TipTap 渲染，**不要用 `v-html` 直接注入用户 HTML**。
- 自动保存：编辑后 2 秒防抖调用 `reportApi.update`；`onBeforeRouteLeave` 先 `saveNow()`，失败时弹确认让用户决定是否放弃；刷新/关闭页面由 `beforeunload` 拦截未保存修改。
- 导出、版本、AI 优化、定时生成、分享目前只是占位入口（toast 提示后续接入），对应后端接口/表结构见报告模块章节。
- 移动端（`< 1024px`）为只读画布，隐藏侧栏/配置/AI 栏，预览模式同样隐藏编辑 UI 且不响应编辑快捷键。
- 依赖：拖拽排序用 `vue-draggable-plus`，富文本用 TipTap；两者已加入 `package.json`，不要引入其他拖拽/富文本库。

## 开发约定

- 注释、UI 文案、文档均使用中文；关键业务逻辑需要中文注释（见 README 贡献规范）。
- 新接口放在 `/api/v1/*`；如果确实要做 Phase 2 的版本隔离，再按 `/api/v2/*` 新建，不要混用。
- `docs/03-api-design.md` 中「成功 code=200」「错误码 40401」等示例与当前代码（`code=0`、`2001/2002`）不一致，以代码为准；修改相关逻辑时顺手修正文档。
- `ai/AiProvider.java` 是未使用的遗留接口，真正的抽象是 `ai/llm/LLMProvider`，不要在新代码中使用 `AiProvider`。

## 编码行为准则

Behavioral guidelines to reduce common LLM coding mistakes. Merge with project-specific instructions as needed.

**Tradeoff:** These guidelines bias toward caution over speed. For trivial tasks, use judgment.

### 1. Think Before Coding

**Don't assume. Don't hide confusion. Surface tradeoffs.**

Before implementing:
- State your assumptions explicitly. If uncertain, ask.
- If multiple interpretations exist, present them - don't pick silently.
- If a simpler approach exists, say so. Push back when warranted.
- If something is unclear, stop. Name what's confusing. Ask.

### 2. Simplicity First

**Minimum code that solves the problem. Nothing speculative.**

- No features beyond what was asked.
- No abstractions for single-use code.
- No "flexibility" or "configurability" that wasn't requested.
- No error handling for impossible scenarios.
- If you write 200 lines and it could be 50, rewrite it.

Ask yourself: "Would a senior engineer say this is overcomplicated?" If yes, simplify.

### 3. Surgical Changes

**Touch only what you must. Clean up only your own mess.**

When editing existing code:
- Don't "improve" adjacent code, comments, or formatting.
- Don't refactor things that aren't broken.
- Match existing style, even if you'd do it differently.
- If you notice unrelated dead code, mention it - don't delete it.

When your changes create orphans:
- Remove imports/variables/functions that YOUR changes made unused.
- Don't remove pre-existing dead code unless asked.

The test: Every changed line should trace directly to the user's request.

### 4. Goal-Driven Execution

**Define success criteria. Loop until verified.**

Transform tasks into verifiable goals:
- "Add validation" → "Write tests for invalid inputs, then make them pass"
- "Fix the bug" → "Write a test that reproduces it, then make it pass"
- "Refactor X" → "Ensure tests pass before and after"

For multi-step tasks, state a brief plan:
```
1. [Step] → verify: [check]
2. [Step] → verify: [check]
3. [Step] → verify: [check]
```

Strong success criteria let you loop independently. Weak criteria ("make it work") require constant clarification.

---

**These guidelines are working if:** fewer unnecessary changes in diffs, fewer rewrites due to overcomplication, and clarifying questions come before implementation rather than after mistakes.
