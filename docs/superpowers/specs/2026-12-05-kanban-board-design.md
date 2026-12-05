# 团队看板（Kanban）设计文档

日期：2026-12-05
状态：待确认

## 1. 目标与范围

在团队空间下提供项目级 Kanban 看板，管理分析任务从创建到完成的整个生命周期，并支持多人实时协作。

### 目标

- 每行任务归属于一个团队下的一个项目，四列状态：`todo / in_progress / review / done`。
- 支持拖拽排序、跨列移动，移动使用乐观锁避免覆盖他人操作。
- 任务包含分类、优先级、负责人、截止日期、关联报告/画像/竞品、AI 辅助标记、父子任务。
- 任务评论支持 Markdown 与 `@成员` 提及；被提及者在线时实时收到提示。
- 所有看板操作通过 Spring 事件异步写入 `activity_logs`，看板页与任务详情可查看活动流。
- 看板通过 WebSocket 实时同步其他成员的任务变更。
- 移动端降级为单列 + 底部状态 tab。

### 非目标

- 不新建站内通知表/通知中心；@ 提及只做 WebSocket 实时提示 + 活动流留痕（用户已确认）。
- 不做看板任务的定时提醒/邮件。
- 不把报告、画像、竞品模块的历史操作回填进活动流；`activity_logs` 从本阶段开始记录看板事件，结构支持后续扩展。
- 不做子任务的独立看板视图；仅支持字段、详情面板内的子任务列表与卡片计数。
- 不做任务归档/回收站；删除为硬删除。

## 2. 数据模型

新增迁移 `backend/src/main/resources/db/migrations/2026-12-05-kanban-board.sql`，并同步 `db/init.sql`。脚本使用 `CREATE TABLE IF NOT EXISTS`、`SET NAMES utf8mb4`，可重复执行。

### 2.1 board_tasks

| 列 | 类型 | 约束/说明 |
|---|---|---|
| id | BIGINT | PK AUTO_INCREMENT |
| team_id | BIGINT | NOT NULL，FK teams ON DELETE CASCADE |
| project_id | BIGINT | NOT NULL，FK projects ON DELETE CASCADE |
| parent_task_id | BIGINT | NULL，FK board_tasks ON DELETE SET NULL |
| title | VARCHAR(200) | NOT NULL |
| description | TEXT | NULL，前端 TipTap 输出 HTML |
| status | VARCHAR(20) | NOT NULL DEFAULT 'todo'，todo/in_progress/review/done |
| category | VARCHAR(30) | NOT NULL DEFAULT 'research'，research/competitor/persona/strategy/report/tech/custom |
| priority | VARCHAR(20) | NOT NULL DEFAULT 'normal'，low/normal/high/urgent |
| assignee_id | BIGINT | NULL，FK users ON DELETE SET NULL |
| created_by_user_id | BIGINT | NOT NULL，FK users ON DELETE RESTRICT |
| due_date | DATE | NULL |
| position | INT | NOT NULL DEFAULT 0，同项目同状态内升序 |
| ai_assisted | TINYINT(1) | NOT NULL DEFAULT 0 |
| related_report_id | BIGINT | NULL，FK reports ON DELETE SET NULL |
| related_persona_id | BIGINT | NULL，FK personas ON DELETE SET NULL |
| related_competitor_id | BIGINT | NULL，FK competitors ON DELETE SET NULL |
| completed_at | DATETIME | NULL，status=done 时写入，移出时清空 |
| created_at / updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP / ON UPDATE |

索引：`(project_id, status, position)`、`(team_id, status)`、`(assignee_id)`、`(parent_task_id)`、`(related_report_id)`。

### 2.2 board_comments

| 列 | 类型 | 约束/说明 |
|---|---|---|
| id | BIGINT | PK |
| task_id | BIGINT | NOT NULL，FK board_tasks ON DELETE CASCADE |
| user_id | BIGINT | NOT NULL，FK users ON DELETE RESTRICT |
| content | TEXT | NOT NULL，Markdown 原文 |
| mentioned_users | JSON | NULL，用户 ID 数组 |
| created_at / updated_at | DATETIME | 同上 |

索引：`(task_id, created_at)`。

### 2.3 activity_logs

| 列 | 类型 | 约束/说明 |
|---|---|---|
| id | BIGINT | PK |
| team_id | BIGINT | NOT NULL，FK teams ON DELETE CASCADE |
| user_id | BIGINT | NULL，系统活动为 NULL，FK users ON DELETE SET NULL |
| actor_type | VARCHAR(20) | NOT NULL，user/ai/system |
| action | VARCHAR(50) | NOT NULL，created/updated/moved/commented/completed/assigned/deleted/mentioned |
| entity_type | VARCHAR(50) | NOT NULL，本阶段为 task |
| entity_id | BIGINT | NOT NULL |
| metadata | JSON | NULL，如旧状态/新状态、负责人、标题 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP |

索引：`(team_id, created_at)`、`(entity_type, entity_id)`。

### 2.4 position 策略

- 新建任务：`max(position)+1000`；首条为 1000。
- 移动：目标位置取前后邻任务 position 的中值。
- 整数中值在频繁插入后会退化（间隙 ≤ 1）：此时在同一事务内把目标列按 1000 步长重排，再写入目标位置，响应中返回 `rebalanced=true`，前端收到后静默重拉看板。
- 所有排序同时按 `position ASC, id ASC`，保证稳定。

## 3. 后端设计

包路径 `com.marketai.backend.board` 下分层，避免继续膨胀 `controller/service` 根目录：

```
board/
  controller/BoardTaskController.java
  controller/BoardCommentController.java
  controller/ActivityController.java
  dto/  CreateBoardTaskRequest, UpdateBoardTaskRequest, MoveBoardTaskRequest, CreateCommentRequest
  vo/   BoardTaskVO, BoardTaskGroupVO, BoardCommentVO, ActivityLogVO, MoveTaskResultVO
  entity/BoardTask, BoardComment, ActivityLog
  mapper/BoardTaskMapper, BoardCommentMapper, ActivityLogMapper
  service/BoardTaskService(+impl), BoardCommentService(+impl), ActivityService(+impl)
  event/BoardActivityEvent, BoardActivityPublisher
  listener/BoardActivityListener
  ws/BoardWebSocketHandler, BoardHandshakeInterceptor
```

实体与 Mapper 按项目现有 MyBatis-Plus 风格；`metadata`、`mentioned_users` 以 String 存储，由 Service 用 `ObjectMapper` 解析。

### 3.1 权限

统一走 `TeamAccessService`：

| 操作 | 最低角色 |
|---|---|
| 查看任务/评论/活动流 | viewer |
| 创建、更新、移动、评论、删除任务 | editor |
| 查看/筛选活动流 | viewer |

- 任务必须属于当前团队；`projectId` 必须属于当前团队（`requireProject`）。
- `assigneeId` 必须是该团队 active 成员。
- 关联资源必须同团队：`related_report_id` 校验报告团队；`related_persona_id` / `related_competitor_id` 校验归属该项目。
- `parent_task_id` 必须属于同一项目，禁止自引用与循环（仅允许一层父子关系：父任务自身不能有父任务）。
- 所有失败沿用 HTTP 200 + 8xxx。

新增错误码：

- `BOARD_TASK_NOT_FOUND(8014, "看板任务不存在")`
- `BOARD_TASK_CONFLICT(8015, "任务已被其他成员移动，请刷新后重试")`

### 3.2 接口

前缀 `/api/v2/board`，活动流 `/api/v2/activities`。全部返回 `Result<T>`。

1. `GET /api/v2/board/tasks?projectId={id}`
   - 返回 `{ todo: [...], in_progress: [...], review: [...], done: [...] }`。
   - 每个任务含 `commentCount`、`subtaskCount`，负责人 `assignee {id,nickname,avatarUrl}`。
   - 排序 `position, id`。
2. `POST /api/v2/board/tasks`
   - 字段：projectId、title、description、status、category、priority、assigneeId、dueDate、aiAssisted、parentTaskId、related*。
   - 返回创建后的 `BoardTaskVO`。
3. `PUT /api/v2/board/tasks/{id}`
   - 全量更新：`title` 必填，其余可空字段传 null 即清空（前端每次提交完整可编辑字段）。
   - 状态变化时维护 `completed_at` 并写活动。
4. `PUT /api/v2/board/tasks/{id}/move`
   - 请求 `{ newStatus, newPosition, oldStatus, oldPosition }`；`newPosition` 是目标列内 0 基索引，`oldPosition` 是任务当前持久化的 position 数值。
   - 先校验 id+team，再比对数据库当前 `status/position` 与 `oldStatus/oldPosition`，不一致返回 8015。
   - 更新 status/position/completed_at；必要时重排目标列。
   - 返回 `{ task, rebalanced }`。
5. `DELETE /api/v2/board/tasks/{id}`
   - 硬删除任务与评论；子任务 `parent_task_id` 置 NULL。
6. `POST /api/v2/board/tasks/{id}/comments`
   - 请求 `{ content }`，长度 1–5000；解析 `@昵称` 为成员 ID，作者不通知自己。
   - 返回评论；广播 `comment_added`；向被提及者推送 `mention`。
7. `GET /api/v2/board/tasks/{id}/comments`
   - 升序返回评论，含作者信息与提及用户简要信息。
8. `GET /api/v2/activities?teamId={id}&limit=20&beforeId={id}&entityType={t}&entityId={id}`
   - 按 `teamId` 校验 viewer；默认按 `created_at DESC, id DESC`，`beforeId` 游标分页，limit 1–100。
   - 返回 `items`，含 actor 信息与 metadata 解析后的对象。

### 3.3 活动事件

- Service 完成写操作后 `ApplicationEventPublisher.publishEvent(new BoardActivityEvent(...))`。
- `BoardActivityListener` 使用 `@TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)` + `@Async("boardAsyncExecutor")`。
- 新增 `BoardAsyncConfig`：`@EnableAsync`，注册 `boardAsyncExecutor`（虚拟线程）。监听器写 `activity_logs`，成功后通过 WebSocket 推送 `activity` 消息。
- 监听器异常只记日志，不影响业务请求。
- 记录内容：创建/更新（含变更字段）/移动（旧列→新列）/完成/指派/评论/删除/提及。

### 3.4 WebSocket

- 端点：`/ws/board/**`，实际路径 `/ws/board/{projectId}?token=JWT`。
- 注册：`registry.addHandler(boardWebSocketHandler, "/ws/board/**").addInterceptors(webSocketAuthInterceptor, boardHandshakeInterceptor)`；路径参数自行解析。
- `BoardHandshakeInterceptor`：
  - 复用 `WebSocketAuthInterceptor` 写入的 `userId`；
  - 从 URI 解析 `projectId`，查询项目并校验用户是该团队 active 成员；
  - 通过则写入 `projectId`、`teamId`，否则拒绝握手。
- `BoardWebSocketHandler`：
  - 会话按 projectId 分组。
  - 消息类型：`task_created`、`task_updated`、`task_moved`、`task_deleted`、`comment_added`、`activity`、`mention`。
  - 广播前按项目团队查询 active 成员 ID 集合，只发给 active 成员会话（成员被移除后即使连接未断也收不到）。
  - 发送失败移除会话。
- 前端用 `@vueuse/core` 的 `useWebSocket`，断线自动重连；收到自己触发的消息时按 `actorId === 当前用户` 忽略，避免与乐观更新重复。

## 4. 前端设计

### 4.1 路由与导航

- 新增 `/projects/:id/board`，`name: 'project-board'`，`requiresAuth`，breadcrumb `['项目', ':project', '看板']`。
- 在项目详情页的项目导航中加入「看板」入口。

### 4.2 页面

`frontend/src/views/board/BoardView.vue`：

- 顶部：项目名、成员头像组（来自团队 store；未加载时拉 `/teams/{id}`）、「活动流」按钮、「新增任务」按钮。
- 四列 `grid-cols-4`，每列标题 + 数量；`vue-draggable-plus` 支持同列/跨列拖拽。
- 拖拽：拖起卡片放大 + 阴影 + 半透明；空列显示虚线占位。
- 拖拽结束先本地更新（乐观），调用 move；失败回滚到快照、toast 并重拉；`rebalanced=true` 时静默重拉。
- 移动端（`< 1024px`）：单列显示当前状态，底部 tab 切换四列；禁用拖拽，通过详情面板改状态。
- 详情面板右侧滑出 480px，移动端全屏。
- 活动流：点击顶部按钮打开右侧抽屉（团队最近活动，20 条/页，滚动加载）；任务详情内为单任务历史。

### 4.3 组件与状态

```
components/board/
  BoardColumn.vue      props: status, tasks；拖拽容器
  TaskCard.vue         props: task；点击打开详情
  TaskDetailDrawer.vue 标题失焦保存、TipTap 描述、字段编辑、评论、子任务、活动历史
  MentionInput.vue     @ 触发成员下拉，插入 @昵称
  ActivityFeed.vue     props: teamId, entityType?, entityId?；分页 + WS
  CommentItem.vue      marked + DOMPurify 渲染 Markdown，@ 高亮
composables/useBoard.ts
```

- `useBoard.ts`：任务分组、CRUD、拖拽、乐观更新与回滚、WebSocket 消息处理、请求去重。
- 评论 Markdown：新增依赖 `marked` + `dompurify`（当前未安装）；**必须经过 DOMPurify 后再 v-html**，不允许直接渲染 marked 输出。
- 任务描述是 TipTap HTML；卡片摘要用 DOM 解析/正则剥离标签并截断，不使用 v-html。
- 相对时间用 dayjs（已安装）。
- 优先级左侧 4px 色条：urgent 红、high 橙、normal 蓝、low 灰；分类标签着色。
- 卡片底部：负责人头像、截止日期（逾期红色）、评论数、子任务数。

### 4.4 交互细节

- 新增任务：列顶部「+」或顶部按钮，默认落在 todo；弹层包含标题、分类、优先级、负责人、截止日期。
- 详情字段变更立即保存；标题失焦保存；描述 800ms 防抖保存。
- 删除任务需确认。
- 冲突处理：8015 时提示「任务已被其他成员移动」并重拉看板。
- 活动图标：user 头像；ai sparkle 图标；system gear 图标；点击 task 活动打开详情，report 活动跳报告编辑器，persona/competitor 跳对应项目页。

## 5. 测试

后端沿用纯 Mockito 单元测试，不启动 Spring 上下文：

- `BoardTaskServiceImplTest`：创建校验（团队/项目/负责人/关联资源）、列表分组与排序、move 中值/重排/冲突/completed_at、update 字段与状态、删除时子任务解绑。
- `BoardCommentServiceImplTest`：Markdown 原文保存、@ 解析（昵称/邮箱前缀、忽略非成员、去重、不通知作者）、评论数。
- `ActivityServiceImplTest`：事件落库字段、分页游标、团队校验、metadata 序列化。
- `BoardHandshakeInterceptorTest`：无 userId 拒绝、跨团队拒绝、非成员拒绝、成功写入属性。
- `BoardWebSocketHandlerTest`：按项目广播、只发给 active 成员、发送失败移除会话。

前端无测试框架，以 `npm run build`（vue-tsc）为通过标准。

## 6. 文档与迁移

- `db/init.sql` 追加三张表；迁移脚本 `2026-12-05-kanban-board.sql` 幂等。
- 更新 `CLAUDE.md`：看板模块章节、权限、WS、错误码 8014/8015、position 策略。
- 更新 `docs/02-database-schema.md`、`docs/03-api-design.md`、README 功能列表。

## 7. 设计决策与理由

| 决策 | 理由 |
|---|---|
| 提及通知不落库，WS + 活动流 | 用户确认；避免为单点需求引入通知中心。活动流提供可追溯记录。 |
| position 用 INT + 中值 + 间隙不足时重排 | 按需求指定 INT；重排解决整数中值退化，避免改列类型。 |
| move 乐观锁只校验 oldStatus/oldPosition | 与需求一致；普通 PUT 不要求版本号，避免编辑描述时被移动冲突阻塞。 |
| 删除权限给 editor | 与项目/报告编辑权限一致；viewer 只读。删除有确认弹窗。 |
| 删除任务保留子任务并解绑 | 避免级联删除用户未要求删除的任务。 |
| 评论 Markdown 加 DOMPurify | marked 输出 HTML，直接 v-html 有 XSS 风险；项目已有分享页等外部内容场景，必须净化。 |
| 活动事件 AFTER_COMMIT + 异步 | 事务回滚时不产生脏日志；记录失败不影响主流程。 |
| WS 广播前查 active 成员 | 与现有同步进度 WS 一致，成员被移除后立即停止推送。 |
| 活动流查询支持 entityType/entityId | 详情面板需要单任务历史，且不新增第 9 个接口。 |
