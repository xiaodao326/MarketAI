# 报告内联批注实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在报告编辑器内交付团队内联批注：文本锚定高亮、线程讨论、@ 提及、AI 共识建议与一键应用、转看板任务、WebSocket 实时同步。

**Architecture:** 新增 `com.marketai.backend.annotation` 分包，沿用团队隔离与 `Result<T>`；批注锚定用相对字符偏移 + 文本 + 前后上下文，前端用 Range/getClientRects 渲染 overlay 高亮。AI 通过现有 `LLMProvider` 生成建议，Redis 缓存 24h；应用建议时修改 block、递增报告版本并写 `report_versions` 快照。事件经 `AFTER_COMMIT` 异步广播到 `/ws/report-annotations/{reportId}`。

**Tech Stack:** Spring Boot 3.2.3 / Java 21 / MyBatis-Plus 3.5.5 / MySQL 8 / Redis / Spring WebSocket / Jsoup 1.17.2 / Vue 3 + TypeScript + Tailwind / TipTap / marked + DOMPurify / vue-draggable-plus。

**Spec:** `docs/superpowers/specs/2026-12-05-report-annotations-design.md`

## Global Constraints

- 中文注释、UI 文案、文档。
- 接口统一 `/api/v2`，返回 `Result<T>`，成功 `code=0`；业务失败 HTTP 200 + 7xxx/8xxx，不用真实 403。
- 团队隔离统一走 `TeamAccessService.requireReport`；报告不存在 7001、跨团队 8002、角色不足 8004。
- 新增错误码：7015 批注不存在、7016 批注评论不存在、7017 AI 建议不存在或已过期、7018 AI 建议生成失败、7019 该内容块不支持自动应用修改。
- JSON 列（`selection`、`mentioned_users`）在实体存 `String`，由 Service 用 `ObjectMapper` 解析，不用 TypeHandler。
- 后端测试纯 Mockito，不启动 Spring 上下文；前端无测试框架，`npm run build` 必须 exit 0。
- 不新增前端依赖（marked/dompurify/@vueuse/core/TipTap 已存在）；不新增后端依赖（Jsoup 已存在）。
- 不提交 `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、前端生成的 `*.d.ts`。
- 不 push；每任务在本地 main 提交。

## Review Focus

1. **报告内容变化后的锚定**：block 文本被编辑后，偏移失效不得把批注高亮到错误文本；应回退文本搜索 + 前后上下文，找不到则标记 orphan 且不渲染（Task 8 的 `resolveAnchor` 验证步骤）。
2. **跨团队泄露**：批注、评论、AI 建议、WebSocket 消息只能作用于报告所属团队（Task 2/3/7 的 8002 与握手测试）。
3. **AI HTML XSS 与版本正确性**：`rich_text` 的 AI 输出必须经 Jsoup 白名单净化；应用后 `version+1` 且 `report_versions` 快照与新 blocks 一致（Task 5 测试）。
4. **AI 自动触发重复**：并发评论不得重复插入 AI 评论；最后一条是 AI 评论时不得递归触发（Task 4 Redis 锁与 last-is-user 测试）。
5. **角色边界**：viewer 可创建批注/评论，但不能解决/删除/转任务/应用 AI；评论作者可编辑自己的评论，admin 可管理任意评论（Task 3 测试）。

---

## 文件结构

后端新增：

```
backend/src/main/java/com/marketai/backend/annotation/
  controller/AnnotationController.java
  dto/CreateAnnotationRequest.java, SelectionInfo.java, UpdateAnnotationRequest.java,
      CreateAnnotationCommentRequest.java
  vo/AnnotationVO.java, AnnotationCommentVO.java, AnnotationSelectionVO.java,
     AiSuggestionVO.java, ApplySuggestionVO.java, ConvertTaskVO.java
  entity/Annotation.java, AnnotationComment.java
  mapper/AnnotationMapper.java, AnnotationCommentMapper.java
  service/AnnotationService.java, AnnotationCommentService.java, AnnotationAiService.java,
          AnnotationAccessService.java
  service/impl/AnnotationServiceImpl.java, AnnotationCommentServiceImpl.java,
               AnnotationAiServiceImpl.java, AnnotationAccessServiceImpl.java
  support/AnnotationBlockSupport.java, AnnotationSuggestionCache.java
  event/AnnotationEvent.java, AnnotationEventPublisher.java, AnnotationCommentCreatedEvent.java
  listener/AnnotationEventListener.java, AnnotationAutoAiListener.java
  ws/AnnotationWebSocketHandler.java, AnnotationHandshakeInterceptor.java
backend/src/main/java/com/marketai/backend/common/mention/MentionParser.java
backend/src/main/java/com/marketai/backend/common/vo/UserBriefVO.java
backend/src/main/java/com/marketai/backend/config/AnnotationAsyncConfig.java
backend/src/main/resources/prompts/annotation_consensus.txt, annotation_suggestion.txt
```

修改：`common/ResultCode.java`、`ai/datasource/ws/WebSocketConfig.java`、`board/service/impl/BoardCommentServiceImpl.java`（改用共用 MentionParser）、`db/init.sql`。

前端新增：

```
frontend/src/types/annotation.ts
frontend/src/api/annotation.ts
frontend/src/composables/useAnnotations.ts
frontend/src/utils/textSelection.ts
frontend/src/utils/markdown.ts
frontend/src/utils/relativeTime.ts
frontend/src/components/common/MentionInput.vue（从 board 迁移）
frontend/src/components/reports/AnnotationLayer.vue
frontend/src/components/reports/AnnotationSidebar.vue
frontend/src/components/reports/AnnotationThread.vue
frontend/src/components/reports/AnnotationCommentItem.vue
```

修改：`ReportCanvas.vue`、`ReportEditView.vue`、`CommentItem.vue`、`ActivityFeed.vue`、`TaskDetailDrawer.vue`。

---

### Task 1: 批注数据表与迁移

**Files:**
- Create: `backend/src/main/resources/db/migrations/2026-12-05-report-annotations.sql`
- Modify: `backend/src/main/resources/db/init.sql`（末尾追加）

**Interfaces:**
- Produces: `annotations`、`annotation_comments`，列/索引/FK 严格按 spec §3.1–3.2。

- [ ] **Step 1: 编写迁移与 init.sql**

迁移文件以 `SET NAMES utf8mb4;` 开头，两张表 `CREATE TABLE IF NOT EXISTS`：

- `annotations`：FK `report_id→reports CASCADE`、`user_id→users RESTRICT`、`resolved_by_user_id→users SET NULL`；索引 `(report_id,status)`、`(report_id,block_id)`、`(user_id)`。
- `annotation_comments`：FK `annotation_id→annotations CASCADE`、`user_id→users RESTRICT`；索引 `(annotation_id,created_at)`。
- `updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP`；`is_ai_generated TINYINT(1) NOT NULL DEFAULT 0`；`selection JSON NOT NULL`；`mentioned_users JSON NULL`。

- [ ] **Step 2: 临时库验证幂等**

```bash
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" -e "DROP DATABASE IF EXISTS marketai_annotation_verify; CREATE DATABASE marketai_annotation_verify CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_annotation_verify < backend/src/main/resources/db/init.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_annotation_verify < backend/src/main/resources/db/migrations/2026-12-05-report-annotations.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_annotation_verify < backend/src/main/resources/db/migrations/2026-12-05-report-annotations.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" -e "USE marketai_annotation_verify; SHOW TABLES LIKE 'annotation%'; SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA='marketai_annotation_verify' AND TABLE_NAME='annotations' AND CONSTRAINT_TYPE='FOREIGN KEY';"
```

Expected：两张表；annotations 外键数 3；第二次迁移无报错。完成后删库。

- [ ] **Step 3: Commit**

```bash
git add backend/src/main/resources/db/init.sql backend/src/main/resources/db/migrations/2026-12-05-report-annotations.sql
git commit -m "feat(annotation): 新增报告批注与评论表"
```

---

### Task 2: 共用提及解析、实体、列表接口

**Files:**
- Create: `common/mention/MentionParser.java`（从 `board/support/BoardMentionParser.java` 移动）
- Delete: `board/support/BoardMentionParser.java`
- Modify: `board/service/impl/BoardCommentServiceImpl.java`
- Modify: `board/.../BoardMentionParserTest` → `common/mention/MentionParserTest.java`
- Create: `annotation/entity/Annotation.java`, `AnnotationComment.java`
- Create: `annotation/mapper/AnnotationMapper.java`, `AnnotationCommentMapper.java`
- Create: `common/vo/UserBriefVO.java`
- Create: `annotation/vo/AnnotationSelectionVO.java`, `AnnotationCommentVO.java`, `AnnotationVO.java`
- Create: `annotation/service/AnnotationService.java`, `AnnotationAccessService.java`
- Create: `annotation/service/impl/AnnotationServiceImpl.java`, `AnnotationAccessServiceImpl.java`
- Create: `annotation/controller/AnnotationController.java`
- Modify: `common/ResultCode.java`
- Test: `annotation/AnnotationServiceImplTest.java`

**Interfaces:**
- Produces:
  - `List<AnnotationVO> AnnotationService.list(Long reportId)`
  - `Annotation requireAnnotation(Long id)`、`Report requireReport(Long reportId, Role minRole)`、`Report requireReportForAnnotation(Long annotationId, Role minRole)`（`AnnotationAccessService`）
  - `UserBriefVO { Long id; String nickname; String avatarUrl; }`
  - `AnnotationSelectionVO { int startOffset; int endOffset; String text; String prefix; String suffix; }`
  - `AnnotationCommentVO { Long id; Long annotationId; UserBriefVO author; String content; List<UserBriefVO> mentionedUsers; boolean aiGenerated; LocalDateTime createdAt; LocalDateTime updatedAt; }`
  - `AnnotationVO { Long id; Long reportId; Long userId; UserBriefVO author; String blockId; AnnotationSelectionVO selection; String highlightType; String status; UserBriefVO resolvedBy; LocalDateTime resolvedAt; LocalDateTime createdAt; LocalDateTime updatedAt; List<AnnotationCommentVO> comments; }`
  - `MentionParser.parse(String content, List<TeamMember> members, Map<Long, User> users) : List<Long>`
- Consumes: `TeamAccessService.requireReport`、`ReportMapper`、`UserMapper`、`ReportBlockValidator.parseBlocks`。

- [ ] **Step 1: 写失败测试**

```java
@ExtendWith(MockitoExtension.class)
@DisplayName("批注服务")
class AnnotationServiceImplTest {
    @Mock AnnotationMapper annotationMapper;
    @Mock AnnotationCommentMapper commentMapper;
    @Mock ReportMapper reportMapper;
    @Mock UserMapper userMapper;
    @Mock TeamAccessService teamAccessService;
    private AnnotationServiceImpl service;

    @Test void listReturnsAnnotationsWithCommentsGrouped() {
        // 两个批注、3 条评论（含 AI 评论、提及用户）
        // 断言按创建时间排序、评论按 createdAt/id 升序、作者/提及信息填充
    }
    @Test void listRejectsCrossTeamReport() {
        // teamAccessService.requireReport -> TEAM_FORBIDDEN(8002)
    }
    @Test void listReturnsEmptyForReportWithoutAnnotations() { }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=AnnotationServiceImplTest`
Expected: 编译失败。

- [ ] **Step 3: 实现**

- 移动 `BoardMentionParser`：类名改 `MentionParser`，包 `com.marketai.backend.common.mention`，逻辑一字不改；更新 `BoardCommentServiceImpl` 注入类型；移动并改包测试类，保证看板测试全绿。
- 实体：`Annotation` 的 `resolvedByUserId/resolvedAt` 加 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`，`updatedAt` 加 `FieldStrategy.NEVER`；`AnnotationComment.aiGenerated` 对应 `is_ai_generated`。
- `ResultCode` 增加 7015–7019。
- `AnnotationServiceImpl.list`：`teamAccessService.requireReport(reportId, VIEWER)` → 批注按 `createdAt,id` 升序 → 评论按 annotationId 分组（一次 IN 查询）→ 批量加载作者/提及用户 → 解析 `selection`/`mentioned_users` JSON。
- Controller：`GET /api/v2/reports/{reportId}/annotations`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='AnnotationServiceImplTest,MentionParserTest,BoardCommentServiceImplTest'`
Expected: 全 PASS（含看板回归）。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/main/java/com/marketai/backend/common backend/src/test/java/com/marketai/backend/annotation backend/src/test/java/com/marketai/backend/common backend/src/main/java/com/marketai/backend/board/service/impl/BoardCommentServiceImpl.java
git commit -m "feat(annotation): 增加批注实体、列表接口与共用提及解析"
```

---

### Task 3: 批注与评论 CRUD、权限、事件

**Files:**
- Create: `annotation/dto/CreateAnnotationRequest.java`, `SelectionInfo.java`, `UpdateAnnotationRequest.java`, `CreateAnnotationCommentRequest.java`
- Create: `annotation/event/AnnotationEvent.java`, `AnnotationEventPublisher.java`, `AnnotationCommentCreatedEvent.java`
- Create: `annotation/service/AnnotationCommentService.java` + `impl/AnnotationCommentServiceImpl.java`
- Modify: `annotation/service/AnnotationService.java` + `impl/AnnotationServiceImpl.java`、`controller/AnnotationController.java`
- Test: `annotation/AnnotationCommentServiceImplTest.java`，修改 `AnnotationServiceImplTest.java`

**Interfaces:**
- Produces:
  - `AnnotationVO create(Long userId, Long reportId, CreateAnnotationRequest req)`
  - `AnnotationVO updateStatus(Long userId, Long annotationId, String status)`
  - `void delete(Long userId, Long annotationId)`
  - `AnnotationVO resolve(Long userId, Long annotationId)`
  - `AnnotationCommentVO create(Long userId, Long annotationId, String content, boolean notify)`
  - `AnnotationCommentVO update(Long userId, Long annotationId, Long commentId, String content)`
  - `void delete(Long userId, Long annotationId, Long commentId)`
  - `AnnotationEventPublisher.publish(AnnotationEvent event)`；`AnnotationEvent { reportId, teamId, annotationId, actorUserId, type, data, mentionedUserIds }`
  - `AnnotationCommentCreatedEvent { Long annotationId }`
- Request：`CreateAnnotationRequest { @NotBlank blockId; @Valid @NotNull selection; String highlightType; @Size(max=5000) String initialComment; }`；`UpdateAnnotationRequest { @NotBlank status; }`；评论内容 1–5000。

- [ ] **Step 1: 写失败测试**

```java
// AnnotationServiceImplTest
@Test void createAcceptsViewerAndDefaultsHighlightType() { /* requireReport(VIEWER)；highlightType=discussion；publish annotation_created */ }
@Test void createRejectsUnknownBlock() { /* PARAM_ERROR */ }
@Test void createRejectsPageBreakBlock() { /* PARAM_ERROR */ }
@Test void createRejectsInvalidSelection() { /* end <= start / text 空 / text>2000 -> 400 */ }
@Test void createWithInitialCommentReturnsItAndPublishesCommentEvent() { /* comments.size=1, comment service called with notify=true */ }
@Test void updateStatusResolvedSetsResolverAndTimestamp() { /* resolvedBy/At 非空 */ }
@Test void updateStatusOpenClearsResolverAndTimestamp() { /* 两字段 null */ }
@Test void updateStatusRejectsConverted() { /* 400；converted 只能走转任务 */ }
@Test void resolveIsIdempotent() { /* 已解决再次调用不重复更新 */ }
@Test void deleteRemovesCommentsAndPublishesDeleted() { }
@Test void viewerCannotResolveOrDelete() { /* 8004 */ }

// AnnotationCommentServiceImplTest
@Test void createAllowsViewerAndParsesMentions() { /* mentioned_users 含作者；notify 列表不含作者 */ }
@Test void createPublishesCommentAndMentionEvents() { }
@Test void createTriggersCommentCreatedEvent() { /* 用于自动 AI */ }
@Test void updateAllowsAuthor() { }
@Test void updateRejectsNonAuthorEditor() { /* 8004 */ }
@Test void updateAllowsAdmin() { }
@Test void deleteAllowsAuthorOrAdmin() { }
@Test void commentNotFoundReturns7016() { }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='AnnotationServiceImplTest,AnnotationCommentServiceImplTest'`
Expected: 编译失败/断言失败。

- [ ] **Step 3: 实现**

- 写操作事务注解；所有加载先 `requireAnnotation`（7015）再 `requireReportForAnnotation`。
- 插入批注/评论前显式设置 `createdAt=updatedAt=now`，保证 POST 响应时间戳非空；更新状态后把返回实体的 `updatedAt` 置为 now（数据库仍由 ON UPDATE 维护）。
- `create`：报告必须已保存（blocks 中存在 blockId）→ 校验 selection（`end>start`、text 非空 ≤2000、prefix/suffix ≤32）→ 插入 → 可选初始评论 → 发布 `annotation_created`。
- 状态：`open/resolved` only；resolved 写 `resolvedBy/At`，open 清空；`converted_to_task` 由 Task 6 专用接口设置。
- 评论：viewer 可创建；`notify=true` 时发布 `comment_added` + `mention`；所有创建都发布 `AnnotationCommentCreatedEvent`（AI 自动分析用）并发布事件；编辑/删除限作者或团队 admin。
- `AnnotationCommentServiceImpl` 独立加载 annotation/report，不依赖 `AnnotationService`，避免循环依赖。
- Controller：POST annotations、PUT/DELETE annotations/{id}、POST resolve、comments GET（复用 list 里的评论）不需要；POST/PUT/DELETE comments。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='AnnotationServiceImplTest,AnnotationCommentServiceImplTest'`
Expected: 全 PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/test/java/com/marketai/backend/annotation
git commit -m "feat(annotation): 支持批注与评论增删改查"
```

---

### Task 4: AI 建议、自动共识触发与缓存

**Files:**
- Create: `backend/src/main/resources/prompts/annotation_consensus.txt`、`annotation_suggestion.txt`
- Create: `annotation/support/AnnotationBlockSupport.java`、`AnnotationSuggestionCache.java`
- Create: `annotation/service/AnnotationAiService.java` + `impl/AnnotationAiServiceImpl.java`
- Create: `annotation/listener/AnnotationAutoAiListener.java`
- Create: `config/AnnotationAsyncConfig.java`
- Modify: `annotation/service/AnnotationCommentService.java` + impl（增加 `createAiComment`）
- Modify: `annotation/controller/AnnotationController.java`（POST ai-suggest）
- Test: `annotation/AnnotationAiServiceImplTest.java`、`AnnotationAutoAiListenerTest.java`

**Interfaces:**
- Produces:
  - `AiSuggestionVO suggest(Long userId, Long annotationId)`；`AiSuggestionVO { String suggestion; String modifiedBlockContent; AnnotationCommentVO comment; }`
  - `void handleCommentCreated(Long annotationId)`（自动共识分析）
  - `AnnotationCommentVO createAiComment(Long userId, Long annotationId, String content)`
  - `AnnotationSuggestionCache.save(Long annotationId, CachedSuggestion)`、`get`、`evict`、`tryLock`、`releaseLock`
  - `AnnotationBlockSupport.extractText(ReportBlock block) : String`、`supportsAiApply(String type) : boolean`
  - `AnnotationAiResult { Boolean consensus; String reason; String suggestion; String modifiedContent; }`
- Redis key：`annotation:suggestion:{id}` TTL 24h；`annotation:ai:lock:{id}` TTL 5min。

- [ ] **Step 1: 写失败测试**

```java
@Test void suggestCallsLlmAndInsertsAiComment() { /* provider.chatStructured 返回 suggestion/modifiedContent；comment.aiGenerated=true；cache.save */ }
@Test void suggestRejectsViewer() { /* 8004 */ }
@Test void suggestLlmFailureReturns7018() { }
@Test void suggestBlankSuggestionReturns7018() { }
@Test void autoSkipsWhenFewerThanThreeComments() { }
@Test void autoSkipsWhenLastCommentIsAi() { }
@Test void autoInsertsOnlyWhenConsensusTrue() { /* consensus=false -> 不插评论 */ }
@Test void autoLockPreventsDuplicateAiComments() { /* tryLock=false -> 不调用 LLM */ }
@Test void autoReleasesLockOnFailure() { }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='AnnotationAiServiceImplTest,AnnotationAutoAiListenerTest'`
Expected: 失败。

- [ ] **Step 3: 实现**

- Prompt 输入：报告标题、block 类型/文本（≤4000 字，rich_text 用 Jsoup 取 text）、选中文本、完整评论（作者/AI 标记，≤6000 字）。
- 手动 `suggest`：editor → 调 `chatStructured(ChatRequest.of(prompt), AnnotationAiResult.class)` → suggestion/modifiedContent 任一为空 → 7018 → `createAiComment`（user_id=当前用户，is_ai_generated=true）→ 缓存 → 返回。
- 自动监听：`@Async("annotationAsyncExecutor")` + `@TransactionalEventListener(phase=AFTER_COMMIT, fallbackExecution=true)`；Redis 锁；评论数 ≥3 且最后一条 `aiGenerated=false`；共识 true 且建议非空才插 AI 评论；自动评论的 `user_id` 取批注作者；无论成功失败都在 finally 释放锁；失败只记日志。
- `AnnotationAsyncConfig` 提供 `annotationAsyncExecutor`（`SimpleAsyncTaskExecutor` + virtual threads）。
- AI 评论通过 `AnnotationCommentService.createAiComment` 插入并发布 `ai_comment_added`；不发布 `AnnotationCommentCreatedEvent`，避免递归。
- Controller：`POST /api/v2/annotations/{id}/ai-suggest`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='AnnotationAiServiceImplTest,AnnotationAutoAiListenerTest,AnnotationCommentServiceImplTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/main/java/com/marketai/backend/config/AnnotationAsyncConfig.java backend/src/main/resources/prompts/annotation_consensus.txt backend/src/main/resources/prompts/annotation_suggestion.txt backend/src/test/java/com/marketai/backend/annotation
git commit -m "feat(annotation): 增加 AI 共识分析与建议生成"
```

---

### Task 5: 应用 AI 建议与报告版本快照

**Files:**
- Modify: `annotation/service/AnnotationAiService.java` + impl、`annotation/controller/AnnotationController.java`
- Modify: `annotation/support/AnnotationBlockSupport.java`
- Test: `AnnotationAiServiceImplTest.java`

**Interfaces:**
- Produces: `ApplySuggestionVO apply(Long userId, Long annotationId)`；`ApplySuggestionVO { String blockId; int version; AnnotationVO annotation; }`
- Consumes: `AnnotationSuggestionCache.get/evict`、`ReportVersionMapper.insert`、`ReportBlockValidator.parseBlocks/writeBlocks`、`ReportMapper.updateById`。

- [ ] **Step 1: 写失败测试**

```java
@Test void applyRichTextSanitizesHtmlAndBumpsVersion() {
    // cache.modifiedContent="<script>x</script><p>新内容</p>"
    // 断言 block.config.html 不含 script；report.version+1；reportVersionMapper.insert 的 blocks 与 version 一致
}
@Test void applyAiInsightReplacesContent() { /* config.content = 文本 */ }
@Test void applyUnsupportedBlockReturns7019() { /* table */ }
@Test void applyWithoutCacheReturns7017() { }
@Test void applyRejectsViewer() { /* 8004 */ }
@Test void applyResolvesAnnotationAndEvictsCache() { }
@Test void applyCreatesVersionWithChangedByAi() { /* changedBy=ai, createdByUserId=操作人 */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=AnnotationAiServiceImplTest`
Expected: 失败。

- [ ] **Step 3: 实现**

- editor 权限；读取缓存并校验 `blockId` 与批注一致；找不到 7017。
- `rich_text`：`Jsoup.clean(content, Safelist.relaxed())` 写 `config.html`；`ai_insight`：写 `config.content`；其他 7019。
- `report.version+1`；`reportMapper.updateById`；插入 `ReportVersion`（新版本、新 blocks JSON、changedBy=ai、createdByUserId=操作人、changeDescription 含批注 id）。
- 批注置 resolved；清缓存；发布 `annotation_updated`；返回新版本。
- Controller：`POST /api/v2/annotations/{id}/apply-ai-suggestion`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=AnnotationAiServiceImplTest`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/test/java/com/marketai/backend/annotation
git commit -m "feat(annotation): 应用 AI 建议并生成报告版本"
```

---

### Task 6: 批注转看板任务

**Files:**
- Modify: `annotation/service/AnnotationService.java` + impl、`controller/AnnotationController.java`
- Test: `AnnotationServiceImplTest.java`

**Interfaces:**
- Produces: `ConvertTaskVO convertToTask(Long userId, Long annotationId)`；`ConvertTaskVO { Long taskId; AnnotationVO annotation; }`
- Consumes: `BoardTaskService.create(Long userId, CreateBoardTaskRequest)`、`BoardTaskVO id`。

- [ ] **Step 1: 写失败测试**

```java
@Test void convertCreatesBoardTaskLinkedToReport() {
    // 断言 CreateBoardTaskRequest: projectId=report.projectId, category=report,
    // relatedReportId=report.id, title 含选中文本摘要, status=todo
}
@Test void convertSetsStatusAndResolvedFields() { /* converted_to_task + resolvedBy/At */ }
@Test void convertRejectsViewer() { /* 8004 */ }
@Test void convertRejectsReportWithoutProject() { /* PARAM_ERROR */ }
@Test void convertRollsBackWhenTaskCreationFails() { /* boardTaskService.create 抛异常 -> 批注状态不变 */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=AnnotationServiceImplTest`
Expected: 失败。

- [ ] **Step 3: 实现**

- editor 权限；report.projectId 为空 → 400。
- 标题：选中文本去空白后截断 80 字，空则“批注跟进”。
- 描述：HTML 转义后的选中文本 + 报告标题 + 最新讨论摘要（最多 5 条）。
- 调 `BoardTaskService.create`；批注状态 `converted_to_task` + resolved 字段；发布 `annotation_updated`；`@Transactional` 保证失败回滚。
- Controller：`POST /api/v2/annotations/{id}/convert-to-task`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=AnnotationServiceImplTest`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/test/java/com/marketai/backend/annotation
git commit -m "feat(annotation): 支持批注转看板任务"
```

---

### Task 7: 批注 WebSocket 实时同步

**Files:**
- Create: `annotation/ws/AnnotationHandshakeInterceptor.java`、`AnnotationWebSocketHandler.java`
- Create: `annotation/listener/AnnotationEventListener.java`
- Modify: `ai/datasource/ws/WebSocketConfig.java`
- Tests: `AnnotationHandshakeInterceptorTest.java`、`AnnotationWebSocketHandlerTest.java`、`AnnotationEventListenerTest.java`

**Interfaces:**
- Produces:
  - `AnnotationWebSocketHandler.broadcast(Long reportId, Map<String,Object> message)`
  - `AnnotationWebSocketHandler.broadcastMention(Long reportId, List<Long> userIds, Map<String,Object> message)`
  - `AnnotationHandshakeInterceptor.ATTR_REPORT_ID`、`ATTR_TEAM_ID`
  - 消息：`{type, actorId, reportId, annotationId, data, timestamp}`；mention 额外定向。
- 事件类型：`annotation_created/updated/deleted`、`comment_added/updated/deleted`、`ai_comment_added`、`mention`。

- [ ] **Step 1: 写失败测试**

```java
// Handshake
@Test void rejectsWithoutUser() { }
@Test void rejectsUnknownReport() { }
@Test void rejectsNonMember() { }
@Test void acceptsMemberAndWritesAttributes() { }
@Test void rejectsMalformedPath() { }

// Handler
@Test void broadcastOnlyToReportAndActiveMembers() { /* 报告 1 成员 user1；报告 2 user1；非成员 user2 -> 只 user1 报告1 */ }
@Test void broadcastSkipsRemovedMembers() { }
@Test void broadcastMentionTargetsOnlyMentionedUsers() { }
@Test void emptyActiveMembersSendsNothing() { }
@Test void nullTeamIdSendsNothing() { }
@Test void sendFailureRemovesSession() { }

// Listener
@Test void listenerBroadcastsAnnotationEvent() { /* type/data/timestamp/activity? */ }
@Test void mentionActionUsesTargetedBroadcast() { /* 空列表 -> 无调用 */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='AnnotationHandshakeInterceptorTest,AnnotationWebSocketHandlerTest,AnnotationEventListenerTest'`
Expected: 失败。

- [ ] **Step 3: 实现**

- 握手：正则 `^/ws/report-annotations/(\\d+)$`；复用 `WebSocketAuthInterceptor.ATTR_USER_ID`；校验报告存在、`(teamId,userId,active)` 成员；写 attrs。
- 注册：`/ws/report-annotations/**`，`addInterceptors(webSocketAuthInterceptor, annotationHandshakeInterceptor)`。
- Handler：按 reportId 分组；每次广播查 active 成员；查询失败不发送；发送失败移除会话；mention 与 active 成员取交集。
- Listener：`@Async("annotationAsyncExecutor")` + AFTER_COMMIT；普通事件 `broadcast`，mention `broadcastMention`，空列表 no-op。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='AnnotationHandshakeInterceptorTest,AnnotationWebSocketHandlerTest,AnnotationEventListenerTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/annotation backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java backend/src/test/java/com/marketai/backend/annotation
git commit -m "feat(annotation): 增加批注 WebSocket 实时同步"
```

---

### Task 8: 前端类型、API、锚定工具与批注层

**Files:**
- Create: `frontend/src/types/annotation.ts`、`api/annotation.ts`、`composables/useAnnotations.ts`、`utils/textSelection.ts`
- Create: `utils/markdown.ts`、`utils/relativeTime.ts`
- Move: `components/board/MentionInput.vue` → `components/common/MentionInput.vue`（更新 TaskDetailDrawer 引用）
- Modify: `components/reports/CommentItem.vue`、`components/board/ActivityFeed.vue`（复用抽取工具）
- Modify: `components/reports/ReportCanvas.vue`（block `data-block-id`、纸张 `relative`、overlay slot）
- Create: `components/reports/AnnotationLayer.vue`
- Modify: `ReportEditView.vue`（仅接入 overlay + 基础状态，详情面板留给 Task 9）
- 验证：`npm run build`

**Interfaces:**
- Produces:
  - `Annotation`, `AnnotationComment`, `AnnotationSelection`, `AiSuggestion`, `ApplySuggestionResult` 类型
  - `annotationApi.list(reportId)`, `create(reportId,data)`, `update(id,{status})`, `remove(id)`, `resolve(id)`, `addComment(id,{content})`, `updateComment(id,commentId,{content})`, `deleteComment(id,commentId)`, `aiSuggest(id)`, `applyAi(id)`, `convertToTask(id)`
  - `useAnnotations(reportId)` 返回 `{ annotations, loading, activeId, filter, hideResolved, visibleAnnotations, activeAnnotation, load, create, resolve, reopen, remove, convertToTask, addComment, updateComment, deleteComment, aiSuggest, applyAi, connect, disconnect, setActive }`
  - `captureSelection(root)`, `resolveAnchor(root, selection)`, `rangeFromOffsets(root,start,end)`, `findBlockRoot(node)`
  - `renderMarkdown(content, mentionNames)`；`formatRelativeTime(value)`
  - `AnnotationLayer` props `{ annotations, activeId, canAnnotate, isMobile, hideResolved }`，emits `create`, `select`

- [ ] **Step 1: 实现类型与 API**

字段与后端 VO 对齐：`aiGenerated`、`selection{startOffset,endOffset,text,prefix?,suffix?}`、`comments`、`status`、`highlightType`。WS URL 为 `${ws|wss}://${location.host}/ws/report-annotations/${reportId}?token=${localStorage.getItem('marketai_token')}`；收到任意事件后重拉列表，`mention` 弹 toast，断线重连后重拉。

- [ ] **Step 2: 实现 textSelection 与高亮**

- `captureSelection`：TreeWalker 累计文本节点；anchor/focus 必须同一 block，否则返回 null；`text` 为选区字符串；`prefix/suffix` 各取 32 字符。
- `resolveAnchor`：偏移命中则用；否则在 block 文本中搜索 `text`，用 prefix/suffix 匹配数评分，选最接近 startOffset 的候选；无候选返回 null。
- AnnotationLayer：Range.getClientRects 生成矩形；overlay 在纸张内，`pointer-events:none`，矩形启用；颜色由 userId 哈希到 8 色；discussion 黄/info 蓝；resolved 灰；隐藏已解决。
- 鼠标选择结束显示浮层（高亮类型 + 可选首条评论），位置在选区下方/上方并 clamp 视口；移动端/预览不启用。

- [ ] **Step 3: 抽取共用工具并接入画布**

- `markdown.ts`：`marked.parse` + `DOMPurify.sanitize` + 文本节点 mention 高亮；`CommentItem.vue` 改用该函数，行为不变。
- `relativeTime.ts`：从 `ActivityFeed.vue` 抽出的中文相对时间；ActivityFeed 改用。
- `MentionInput.vue` 移到 `common`，更新 `TaskDetailDrawer` 导入。
- `ReportCanvas`：BlockRenderer 外层加 `:data-block-id="block.id"`，纸张加 `relative` 并放 `<slot name="overlay" />`。
- `ReportEditView`：把 `AnnotationLayer` 放进 overlay slot；创建前 `await saveNow()`；创建成功后打开批注状态（Task 9 接面板）。

- [ ] **Step 4: 构建验证**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/types/annotation.ts frontend/src/api/annotation.ts frontend/src/composables/useAnnotations.ts frontend/src/utils/textSelection.ts frontend/src/utils/markdown.ts frontend/src/utils/relativeTime.ts frontend/src/components/common/MentionInput.vue frontend/src/components/board frontend/src/components/reports/AnnotationLayer.vue frontend/src/components/reports/ReportCanvas.vue frontend/src/components/reports/CommentItem.vue frontend/src/views/reports/ReportEditView.vue frontend/src/components/board/TaskDetailDrawer.vue
git commit -m "feat(annotation): 增加批注锚定、高亮层与实时订阅"
```

---

### Task 9: 批注侧栏、线程与 AI 建议卡片

**Files:**
- Create: `components/reports/AnnotationSidebar.vue`、`AnnotationThread.vue`、`AnnotationCommentItem.vue`
- Modify: `ReportEditView.vue`、`AnnotationLayer.vue`、`useAnnotations.ts`
- 验证：`npm run build`

**Interfaces:**
- Produces:
  - `AnnotationSidebar` props `{ annotations, activeId, filter, hideResolved }`，emits `select`, `update:filter`, `update:hide-resolved`, `close`
  - `AnnotationThread` props `{ annotation, canEdit, canApply, isMobile }`，emits `close`, `resolve`, `reopen`, `remove`, `convert-to-task`, `add-comment`, `ai-suggest`, `apply-ai`, `update-comment`, `delete-comment`
  - `AnnotationCommentItem` props `{ comment }`
- 复用：`MentionInput`、`renderMarkdown`、`formatRelativeTime`。

- [ ] **Step 1: 实现侧栏**

- 顶部“批注（N）”按钮；侧栏 360px/移动端全屏；过滤全部/待讨论/已解决；“隐藏已解决”开关。
- 条目：选中文字摘要、作者色点、评论数、状态；点击滚动到 `[data-block-id]` 并打开线程。

- [ ] **Step 2: 实现线程**

- 顶部选中文字、状态、操作菜单（解决/重新打开、转任务、删除）；移动端全屏。
- 评论时间线（相对时间）、Markdown（净化 + @ 高亮）、AI 评论卡片（蓝左边框 + sparkle + 应用修改/调整措辞）。
- 底部 `MentionInput` + 提交；作者/admin 可编辑/删除评论。
- 应用 AI 前父组件 `saveNow()`；应用后重载报告与批注；“调整措辞”调用 ai-suggest。

- [ ] **Step 3: 接入 ReportEditView**

- 批注按钮显示数量；侧栏与线程共用一个右侧容器；创建批注后打开线程；解决/删除/转任务后刷新。
- 移动端隐藏创建入口，仅保留查看。

- [ ] **Step 4: 构建验证**

Run: `cd frontend && npm run build`
Expected: exit 0。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/components/reports/AnnotationSidebar.vue frontend/src/components/reports/AnnotationThread.vue frontend/src/components/reports/AnnotationCommentItem.vue frontend/src/components/reports/AnnotationLayer.vue frontend/src/views/reports/ReportEditView.vue frontend/src/composables/useAnnotations.ts
git commit -m "feat(annotation): 增加批注侧栏、线程与 AI 建议卡片"
```

---

### Task 10: 文档、移动端收尾与全量验证

**Files:**
- Modify: `CLAUDE.md`、`docs/02-database-schema.md`、`docs/03-api-design.md`、`README.md`
- Modify: `ReportEditView.vue`（移动端只读细节）
- 验证：后端全量测试 + 前端构建 + 工作区检查

- [ ] **Step 1: 移动端收尾**

- 移动端不显示创建批注浮层/按钮；侧栏与线程全屏；高亮点击可查看。
- 预览模式不显示批注层；公开分享页不加载批注。

- [ ] **Step 2: 更新文档**

- `CLAUDE.md` 新增报告批注章节：两张表、11 个接口、权限矩阵、7015–7019、锚定策略、AI 触发/缓存/应用范围、WS 端点与消息类型、迁移脚本。
- `docs/02-database-schema.md` 增加两张表。
- `docs/03-api-design.md` 增加接口与示例（code=0）。
- `README.md` 功能列表加“报告内联批注”。

- [ ] **Step 3: 全量验证**

```bash
cd backend && mvn test
cd ../frontend && npm run build
git status --short
```

Expected：后端全部测试 PASS（不低于 535 + 新增）；前端 exit 0；`application.yml`/`1.md` 未进入提交。

- [ ] **Step 4: Commit**

```bash
git add CLAUDE.md README.md docs/02-database-schema.md docs/03-api-design.md frontend/src/views/reports/ReportEditView.vue
git commit -m "docs(annotation): 补充批注文档并完成移动端收尾"
```
