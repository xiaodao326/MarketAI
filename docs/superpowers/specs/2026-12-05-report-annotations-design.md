# 报告内联批注设计文档

日期：2026-12-05
状态：待确认

## 1. 目标与范围

在报告编辑器内提供团队内联批注：成员选中报告文本后创建批注，在批注线程中讨论，@ 提及同事；AI 在讨论达到条件时判断是否达成共识并给出修改建议，用户可将建议应用到报告并生成新版本。

### 目标

- 批注锚定到报告 block 内的文本区间，使用相对字符偏移 + 文本指纹 + 前后上下文，报告内容变化后仍尽量定位。
- 批注线程支持 Markdown 评论、@ 提及、编辑/删除自己的评论、解决/重新打开、删除、转为看板任务。
- AI 在评论达到 3 条且最后一条是用户评论时异步判断共识；达成共识则插入 AI 建议评论。也支持手动生成建议。
- 应用 AI 建议支持 `rich_text`（替换 `config.html`）与 `ai_insight`（替换 `config.content`），直接修改报告、递增版本并写入 `report_versions` 快照。
- 批注通过 WebSocket 实时同步；已解决批注灰显并可隐藏；多人批注用不同颜色边框区分。
- 移动端只读查看，不创建批注。

### 非目标

- 不做站内通知表/通知中心；@ 提及只做在线 WS 提示（与看板一致）。
- 公开分享页不展示批注。
- 不做跨 block 选择；一次批注只能锚定一个 block（跨段落但同 block 支持）。
- 不对图表 canvas/echarts 内部文字做批注（无 DOM 文本节点）。
- 不实现批注版本回滚 UI；现有版本弹窗仍为占位。
- 不做评论附件、表情、富文本评论（Markdown 即可）。

## 2. 权限

| 操作 | 最低角色 |
|---|---|
| 查看批注与评论 | viewer |
| 创建批注、添加评论 | viewer |
| 编辑/删除自己的评论 | 评论作者 |
| 编辑/删除任意评论 | admin |
| 解决/重新打开、删除批注、转任务、AI 生成/应用 | editor |

viewer 可以参与讨论，但不能关闭讨论或修改报告。所有失败沿用 HTTP 200 + 8xxx/7xxx。

## 3. 数据模型

新增迁移 `db/migrations/2026-12-05-report-annotations.sql`，并同步 `init.sql`，使用 `CREATE TABLE IF NOT EXISTS`，可重复执行。

### 3.1 annotations

| 列 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | |
| report_id | BIGINT NOT NULL | FK reports ON DELETE CASCADE |
| user_id | BIGINT NOT NULL | 创建者，FK users ON DELETE RESTRICT |
| block_id | VARCHAR(50) NOT NULL | report blocks 中的 block.id |
| selection | JSON NOT NULL | `{startOffset,endOffset,text,prefix,suffix}` |
| highlight_type | VARCHAR(20) NOT NULL DEFAULT 'discussion' | discussion/info |
| status | VARCHAR(20) NOT NULL DEFAULT 'open' | open/resolved/converted_to_task |
| resolved_by_user_id | BIGINT NULL | FK users SET NULL |
| created_at / updated_at | DATETIME | `updated_at ON UPDATE` |
| resolved_at | DATETIME NULL | |

索引：`(report_id,status)`、`(report_id,block_id)`、`(user_id)`。

`selection.prefix/suffix` 最多 32 字符，用于文本变化后的重新定位；不改变 spec 的 `{startOffset,endOffset,text}` 主体。

### 3.2 annotation_comments

| 列 | 类型 | 说明 |
|---|---|---|
| id | BIGINT PK | |
| annotation_id | BIGINT NOT NULL | FK annotations ON DELETE CASCADE |
| user_id | BIGINT NOT NULL | FK users RESTRICT |
| content | TEXT NOT NULL | Markdown 原文，1–5000 字符 |
| mentioned_users | JSON NULL | 用户 ID 数组 |
| is_ai_generated | TINYINT(1) NOT NULL DEFAULT 0 | AI 建议评论 |
| created_at / updated_at | DATETIME | `updated_at ON UPDATE` |

索引：`(annotation_id, created_at)`。

## 4. 后端设计

包路径 `com.marketai.backend.annotation`：

```
annotation/
  controller/AnnotationController.java
  dto/ CreateAnnotationRequest, UpdateAnnotationRequest, SelectionInfo,
       CreateAnnotationCommentRequest, UpdateAnnotationCommentRequest,
       ConvertToTaskRequest(optional)
  vo/ AnnotationVO, AnnotationCommentVO, AnnotationSelectionVO,
      AiSuggestionVO, ApplySuggestionVO, ConvertTaskVO
  entity/Annotation, AnnotationComment
  mapper/AnnotationMapper, AnnotationCommentMapper
  service/AnnotationService, AnnotationCommentService, AnnotationAiService
  service/impl/...
  event/AnnotationEvent, AnnotationEventPublisher
  listener/AnnotationEventListener.java（广播 + 自动 AI）
  ws/AnnotationWebSocketHandler, AnnotationHandshakeInterceptor
  support/AnnotationAnchorValidator, AnnotationBlockSupport
```

### 4.1 接口

前缀 `/api/v2`：

1. `GET /reports/{reportId}/annotations` → `List<AnnotationVO>`，一次返回批注及其评论（注释、作者、提及用户批量加载）。
2. `POST /reports/{reportId}/annotations` → `{blockId, selection, highlightType, initialComment?}`，返回 `AnnotationVO`。创建前要求报告已保存，前端负责 `saveNow()`。
3. `PUT /annotations/{id}` → `{status}`，仅允许 `open/resolved`；editor。
4. `DELETE /annotations/{id}`，级联删除评论；editor。
5. `POST /annotations/{id}/resolve`，幂等；editor；写 `resolved_by/resolved_at`。
6. `POST /annotations/{id}/comments` → `{content}`，Markdown，viewer+；解析 @；返回评论。
7. `PUT /annotations/{id}/comments/{commentId}` → `{content}`；作者或 admin。
8. `DELETE /annotations/{id}/comments/{commentId}`；作者或 admin。
9. `POST /annotations/{id}/ai-suggest`；editor；调用 AI，插入一条 `is_ai_generated=true` 的评论并缓存建议；返回 `{suggestion, modifiedBlockContent, comment}`。
10. `POST /annotations/{id}/apply-ai-suggestion`；editor；应用缓存的建议；返回 `{blockId, version, annotation}`。
11. `POST /annotations/{id}/convert-to-task`；editor；创建看板任务并把批注置为 `converted_to_task`；返回 `{taskId, annotation}`。

新增错误码：7015 批注不存在、7016 批注评论不存在、7017 AI 建议不存在或已过期、7018 AI 建议生成失败、7019 该内容块不支持自动应用修改。

### 4.2 校验与锚定

- `blockId` 必须存在于报告的 blocks 中；`page_break` 不允许批注。
- `selection`：`startOffset >= 0`、`endOffset > startOffset`、`text` 非空且 ≤ 2000 字符、`prefix/suffix` ≤ 32；`highlightType` 仅 discussion/info。
- 不要求后端重算文本内容（后端没有渲染 DOM）；前端保证偏移来自当前已保存的 block 文本。
- 同一 block 允许多个批注；同一用户可对同一段多次批注。

### 4.3 转任务

- 报告必须有 `projectId`（现有报告均关联项目）。
- 调用 `BoardTaskService.create`：`projectId=report.projectId`、`title` 为选中文本摘要（≤80 字，空则“批注跟进”）、`description` 为包含报告链接/选中文本/讨论摘要的 HTML、`category=report`、`relatedReportId=report.id`、`priority=normal`、`status=todo`。
- 批注状态置 `converted_to_task`，同时写 `resolved_by/resolved_at`。
- 在同一事务内完成；任务创建失败整体回滚。

### 4.4 AI

Prompt 资源：`prompts/annotation_consensus.txt`、`prompts/annotation_suggestion.txt`。输入包含报告标题、block 类型与当前文本、选中文本、完整评论线程（作者/AI 标记）、最多 4000 字上下文。输出 JSON：

```json
{ "consensus": true, "reason": "...", "suggestion": "...", "modifiedContent": "..." }
```

- 手动 `ai-suggest`：忽略 `consensus`，始终要求 suggestion + modifiedContent；插入 AI 评论并缓存。
- 自动触发：评论创建事件 `AFTER_COMMIT` + 异步；评论数 ≥ 3 且最后一条是用户评论时执行共识分析；`consensus=true` 且 suggestion 非空才插入 AI 评论；否则不参与。
- 自动触发加 Redis 锁 `annotation:ai:lock:{id}`（NX，5 分钟），避免并发重复触发。
- 建议缓存 Redis `annotation:suggestion:{id}`，JSON `{suggestion,modifiedBlockContent,blockId,createdAt}`，TTL 24 小时；apply 读取不到返回 7017。
- AI 失败：手动返回 7018；自动只记日志，不插入评论。
- 应用范围：
  - `rich_text`：`config.html = Jsoup.clean(modifiedContent, Safelist.relaxed())`；AI 输出按不可信 HTML 处理。
  - `ai_insight`：`config.content = modifiedContent`（纯文本）。
  - 其他类型返回 7019。
- 应用时：保存新 blocks → `report.version+1` → 更新 reports → 插入 `report_versions`（version=新版本、blocks=新快照、changed_by=ai、created_by_user_id=操作人、change_description=“根据批注 #id 的 AI 建议修改”）→ 批注置 resolved → 删除缓存。整体 `@Transactional`。

### 4.5 评论与 @ 提及

- 复用/抽取看板的提及解析：把 `BoardMentionParser` 移到 `common.mention.MentionParser`，看板与批注共用；匹配规则、边界、邮箱本地部分唯一性保持不变。
- `mentioned_users` 存全部解析结果（含作者）；通知列表排除作者。
- 评论事件通过 WebSocket 广播；被提及用户收到 `mention` 消息（在线提示），不落通知表。

### 4.6 WebSocket

- 端点：`/ws/report-annotations/{reportId}?token=JWT`，`WebSocketConfig` 注册 `/ws/report-annotations/**`，先 `WebSocketAuthInterceptor`，再 `AnnotationHandshakeInterceptor`。
- 握手：解析 reportId、校验报告存在、用户是该报告团队的 active 成员；写入 reportId/teamId。
- 广播前重新查询团队 active 成员，只发成员会话；查询失败不发送（fail closed）。
- 消息类型：`annotation_created`、`annotation_updated`、`annotation_deleted`、`comment_added`、`comment_updated`、`comment_deleted`、`ai_comment_added`、`mention`。
- 事件通过 `AnnotationEventPublisher` 发布，`@TransactionalEventListener(AFTER_COMMIT)` + 异步广播；广播失败只记日志。

## 5. 前端设计

### 5.1 文件

```
frontend/src/types/annotation.ts
frontend/src/api/annotation.ts
frontend/src/composables/useAnnotations.ts
frontend/src/utils/textSelection.ts
frontend/src/utils/markdown.ts（从看板 CommentItem 抽取，供批注复用）
frontend/src/utils/relativeTime.ts（从 ActivityFeed 抽取，供批注复用）
frontend/src/components/common/MentionInput.vue（从看板迁移，更新引用）
frontend/src/components/reports/AnnotationLayer.vue
frontend/src/components/reports/AnnotationSidebar.vue
frontend/src/components/reports/AnnotationThread.vue
frontend/src/components/reports/AnnotationCommentItem.vue
```

修改：`ReportCanvas.vue`（block 根加 `data-block-id`、纸张 `relative` + overlay slot）、`ReportEditView.vue`（批注按钮/侧栏/线程/保存后创建/应用后重载）、`CommentItem.vue`/`ActivityFeed.vue`（复用抽取工具）、`TaskDetailDrawer.vue`（MentionInput 路径）。

### 5.2 文本选择与锚定

`textSelection.ts`：

- `findBlockRoot(node)`：向上找 `[data-block-id]`。
- `captureSelection(root)`：用 TreeWalker 累计文本节点长度，把 `Range.startContainer/offset` 与 `endContainer/offset` 转成 block `textContent` 的相对偏移；返回 `{startOffset,endOffset,text,prefix,suffix}`；跨 block 返回 null。
- `rangeFromOffsets(root,start,end)`：按文本节点定位 Range。
- `resolveAnchor(root, selection)`：优先用偏移；若 `textContent.substring(start,end) !== text`，在 block 文本中搜索 `text`，用 `prefix/suffix` 评分并选择最接近原偏移的候选；找不到返回 null（orphaned）。

AnnotationLayer：

- 覆盖层放在画布纸张内，`pointer-events:none`；高亮矩形 `pointer-events:auto`。
- 每个批注用 Range.getClientRects 生成多行矩形，位置 = 矩形 - 纸张 rect；随批注/block 变化、窗口 resize、字体加载重算。
- 高亮：discussion 黄色半透明、info 蓝色半透明；边框颜色由 `userId` 哈希到 8 色调色板；已解决灰色 + 半透明。
- 鼠标选择结束后，若选区在同一 block 且非空，显示“添加批注”浮层；位置在选区下方，空间不足时上方，水平 clamp 视口。
- 浮层包含 highlightType 选择、可选首条评论、提交/取消；移动端、预览模式、公开分享页不启用创建。

### 5.3 侧栏与线程

- 顶部“批注（N）”按钮打开右侧 360px 侧栏；移动端全屏。
- 侧栏过滤：全部/待讨论/已解决；切换“隐藏已解决”；条目显示选中文字摘要、作者色点、评论数、状态；点击滚动到 block 并打开线程。
- 线程复用同一 360px 容器：选中文字、状态、评论时间线（相对时间）、Markdown 评论（DOMPurify 净化 + @ 高亮）、AI 评论卡片（蓝色左边框 + sparkle + 应用修改/调整措辞）。
- 操作：标记已解决/重新打开、转任务（editor）、删除（editor）；评论编辑/删除（作者或 admin）。
- AI 卡片：最新一条 `aiGenerated=true` 评论；应用前 `saveNow()`，应用后重载报告与批注；“调整措辞”重新调用 ai-suggest。
- 创建批注前 `saveNow()`，确保偏移与服务器 blocks 一致。

### 5.4 实时同步

`useAnnotations(reportId)`：加载列表、CRUD、WS 连接；收到任意事件后重拉批注列表（数据量小），打开的线程通过列表刷新；`mention` 弹出 toast；重连后重拉。非本人事件不需要复杂合并。

## 6. 测试

后端纯 Mockito：

- AnnotationService：创建校验（block 存在、selection、highlightType）、查看/编辑/删除权限、resolved_at 维护、转任务调用与状态。
- AnnotationCommentService：Markdown 原样、@ 解析、作者/admin 编辑删除、评论事件。
- AnnotationAiService：Prompt 渲染、共识 true/false、AI 失败、缓存读写、应用 rich_text/ai_insight、其他 block 7019、版本快照与 version+1、缓存过期 7017。
- AnnotationEventListener：达到 3 条且最后为用户才分析；AI 评论不递归触发；Redis 锁。
- AnnotationHandshakeInterceptor / WebSocketHandler：跨团队拒绝、active 成员过滤、mention 定向、fail closed。
- 抽取 `MentionParser` 后，看板原有测试保持通过。

前端无测试框架，`npm run build` 为通过标准；文字偏移/高亮/Range 逻辑做静态检查与手工验证。

## 7. 设计决策与理由

| 决策 | 理由 |
|---|---|
| viewer 可创建批注/评论，editor 才能解决/删除/转任务/应用 AI | 讨论不修改报告内容，放开可提升协作；破坏性操作仍受角色约束（用户确认）。 |
| 转任务真实创建 board_task 并关联报告 | 状态 `converted_to_task` 才有实际交付物；复用已有看板能力（用户确认）。 |
| AI 应用只支持 rich_text / ai_insight | 一段建议文本无法无歧义映射到表格/画像等结构化 block；其他类型返回 7019（用户确认）。 |
| 建议缓存 Redis 24h | 不新增表/列；apply 无需重新调用 AI；过期可重新生成。 |
| AI 评论同时作为建议展示 | `is_ai_generated` 已能标记；手动建议也插入评论，刷新后线程仍可见。 |
| 前端用 overlay 矩形而不是修改 DOM | 不破坏 TipTap/块渲染；多行 Range 天然支持；高亮可精确到字符。 |
| 相对偏移 + 文本 + 前后上下文 | 报告编辑后仍可定位；纯偏移在文本变化后会漂移。 |
| 批注事件 AFTER_COMMIT 异步广播 | 回滚不发假消息；广播失败不影响请求。 |
| 提及复用抽取后的共用解析器 | 与看板行为一致，避免两套边界规则。 |
