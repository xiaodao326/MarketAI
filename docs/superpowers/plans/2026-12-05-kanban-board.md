# 团队看板（Kanban）实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在团队空间下交付项目级 Kanban 看板，包含任务全生命周期、拖拽排序、评论与 @ 提及、活动流与 WebSocket 实时协作。

**Architecture:** 沿用现有团队多租户结构：`/api/v2` + `Result<T>` + `TeamAccessService` 权限；新增 `com.marketai.backend.board` 分包承载实体、服务、事件与 WebSocket。写操作发布 `BoardActivityEvent`，`AFTER_COMMIT` 异步监听器落 `activity_logs` 并经 `/ws/board/{projectId}` 广播；前端 Vue 3 组合式 `useBoard` 管理乐观更新与实时同步。

**Tech Stack:** Spring Boot 3.2.3 / Java 21 / MyBatis-Plus 3.5.5 / MySQL 8 / Spring WebSocket / Vue 3 + TypeScript + Tailwind / vue-draggable-plus / TipTap / marked + DOMPurify / dayjs。

**Spec:** `docs/superpowers/specs/2026-12-05-kanban-board-design.md`

## Global Constraints

- 注释、UI 文案、文档一律简体中文。
- 所有接口返回 `Result<T>`，成功 `code=0`；业务失败 HTTP 200 + `8xxx`，禁止用真实 403 表达团队/角色错误。
- 新接口统一 `/api/v2/board/**` 与 `/api/v2/activities`；请求封装只用 `api/request.ts` 导出的 `v2get/v2post/v2put/v2del`。
- 资源归属校验统一走 `TeamAccessService`：viewer 只读，editor 可建/改/移动/评论/删除；任务不存在 8014，位置冲突 8015。
- JSON 列（`mentioned_users`、`metadata`、`brand_config` 同类）在实体中存 `String`，由 Service 用 `ObjectMapper` 解析，不用 TypeHandler。
- 后端测试是纯 Mockito 单元测试（`@ExtendWith(MockitoExtension.class)`），不启动 Spring 上下文、不连 MySQL/Redis。
- 前端没有测试框架，`npm run build`（vue-tsc + vite build）必须通过。
- 新增前端依赖仅允许 `marked` 与 `dompurify`；拖拽必须用已有的 `vue-draggable-plus`，富文本用已有 TipTap。
- 不提交 `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、前端生成的 `*.d.ts`。
- 不 push；每个任务完成后在本地 main 提交。

## Review Focus

1. **并发移动同一任务**：两个客户端几乎同时拖拽，先到者成功，后到者必须收到 8015 且不能覆盖位置（Task 4 测试 `move_rejectsStaleOldPosition`）。
2. **成员被移除后仍保持 WS 连接**：不得再收到项目看板消息（Task 7 测试 `broadcast_skipsRemovedMembers`）。
3. **跨团队 ID**：`projectId`、任务 ID、关联报告/画像/竞品 ID 混入其他团队时统一 8002，且不返回对方数据（Task 2/3/5 测试）。
4. **@ 提及误匹配与自我通知**：`@Ann` 不得命中 `@Anna`，作者提及自己时本人不收到通知（Task 5 测试）。
5. **评论 Markdown XSS**：`<img src=x onerror=alert(1)>` 渲染后不得执行脚本（Task 9 手工验证步骤）。

---

## 文件结构

后端新增：

```
backend/src/main/java/com/marketai/backend/board/
  entity/BoardTask.java, BoardComment.java, ActivityLog.java
  mapper/BoardTaskMapper.java, BoardCommentMapper.java, ActivityLogMapper.java
  dto/CreateBoardTaskRequest.java, UpdateBoardTaskRequest.java,
      MoveBoardTaskRequest.java, CreateCommentRequest.java
  vo/BoardUserVO.java, BoardTaskVO.java, BoardCommentVO.java,
     MoveTaskResultVO.java, ActivityLogVO.java, BoardCommentCountVO.java
  support/BoardTaskValues.java, BoardMentionParser.java
  service/BoardTaskService.java, BoardCommentService.java, ActivityService.java
  service/impl/BoardTaskServiceImpl.java, BoardCommentServiceImpl.java, ActivityServiceImpl.java
  event/BoardActivityEvent.java, BoardActivityPublisher.java
  listener/BoardActivityListener.java
  ws/BoardWebSocketHandler.java, BoardHandshakeInterceptor.java
  controller/BoardTaskController.java, BoardCommentController.java, ActivityController.java
backend/src/main/java/com/marketai/backend/config/BoardAsyncConfig.java
backend/src/test/java/com/marketai/backend/board/...（各任务测试）
```

修改：`common/ResultCode.java`、`ai/datasource/ws/WebSocketConfig.java`、`db/init.sql`。

前端新增：

```
frontend/src/types/board.ts
frontend/src/api/board.ts
frontend/src/composables/useBoard.ts
frontend/src/views/board/BoardView.vue
frontend/src/components/board/BoardColumn.vue, TaskCard.vue, CreateTaskModal.vue,
  TaskDetailDrawer.vue, MentionInput.vue, CommentItem.vue, ActivityFeed.vue
```

修改：`router/index.ts`、`layouts/MainLayout.vue`、`views/ProjectDetailView.vue`、`package.json`。

---

### Task 1: 数据库建表与迁移

**Files:**
- Create: `backend/src/main/resources/db/migrations/2026-12-05-kanban-board.sql`
- Modify: `backend/src/main/resources/db/init.sql`（追加到文件末尾）

**Interfaces:**
- Produces: 表 `board_tasks`、`board_comments`、`activity_logs`，列与索引严格按 spec §2.1–2.3。

- [ ] **Step 1: 编写迁移与 init.sql**

迁移文件头部写 `SET NAMES utf8mb4;` 与中文注释；三张表全部 `CREATE TABLE IF NOT EXISTS`。`init.sql` 末尾追加同样三张表（无 `IF NOT EXISTS` 也可，但保持项目现有写法一致，使用 `IF NOT EXISTS`）。外键与索引按 spec：

- `board_tasks`：`team_id→teams CASCADE`、`project_id→projects CASCADE`、`parent_task_id→board_tasks SET NULL`、`assignee_id→users SET NULL`、`created_by_user_id→users RESTRICT`、`related_report_id→reports SET NULL`、`related_persona_id→personas SET NULL`、`related_competitor_id→competitors SET NULL`；索引 `(project_id,status,position)`、`(team_id,status)`、`(assignee_id)`、`(parent_task_id)`。
- `board_comments`：`task_id→board_tasks CASCADE`、`user_id→users RESTRICT`；索引 `(task_id,created_at)`。
- `activity_logs`：`team_id→teams CASCADE`、`user_id→users SET NULL`；索引 `(team_id,created_at)`、`(entity_type,entity_id)`。
- 所有时间列 `DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP`，`updated_at` 追加 `ON UPDATE CURRENT_TIMESTAMP`。

- [ ] **Step 2: 在临时库验证全新建表与迁移幂等**

```bash
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" -e "DROP DATABASE IF EXISTS marketai_kanban_verify; CREATE DATABASE marketai_kanban_verify CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_kanban_verify < backend/src/main/resources/db/init.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_kanban_verify < backend/src/main/resources/db/migrations/2026-12-05-kanban-board.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" marketai_kanban_verify < backend/src/main/resources/db/migrations/2026-12-05-kanban-board.sql
mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_PWD" -e "USE marketai_kanban_verify; SHOW TABLES LIKE 'board%'; SHOW TABLES LIKE 'activity_logs'; SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA='marketai_kanban_verify' AND TABLE_NAME='board_tasks' AND CONSTRAINT_TYPE='FOREIGN KEY';"
```

Expected：两次 `SHOW TABLES` 共列出 `board_tasks`、`board_comments`、`activity_logs` 3 张表；`board_tasks` 外键数量为 8；第二次迁移无报错。完成后 `DROP DATABASE marketai_kanban_verify;`。

- [ ] **Step 3: Commit**

```bash
git add backend/src/main/resources/db/init.sql backend/src/main/resources/db/migrations/2026-12-05-kanban-board.sql
git commit -m "feat(board): 新增看板任务、评论与活动流表"
```

---

### Task 2: 任务实体、查询接口与错误码

**Files:**
- Modify: `backend/src/main/java/com/marketai/backend/common/ResultCode.java`
- Create: `board/entity/BoardTask.java`、`board/entity/BoardComment.java`
- Create: `board/mapper/BoardTaskMapper.java`、`board/mapper/BoardCommentMapper.java`
- Create: `board/vo/BoardUserVO.java`、`board/vo/BoardTaskVO.java`、`board/vo/BoardCommentCountVO.java`
- Create: `board/service/BoardTaskService.java`、`board/service/impl/BoardTaskServiceImpl.java`
- Create: `board/controller/BoardTaskController.java`
- Test: `backend/src/test/java/com/marketai/backend/board/BoardTaskServiceImplTest.java`

**Interfaces:**
- Produces:
  - `Map<String, List<BoardTaskVO>> BoardTaskService.listGrouped(Long projectId)`
  - `BoardTaskVO { Long id; Long projectId; Long parentTaskId; String title; String description; String status; String category; String priority; BoardUserVO assignee; BoardUserVO createdBy; LocalDate dueDate; Integer position; Boolean aiAssisted; Long relatedReportId; Long relatedPersonaId; Long relatedCompetitorId; LocalDateTime completedAt; LocalDateTime createdAt; LocalDateTime updatedAt; long commentCount; long subtaskCount; }`
  - `BoardUserVO { Long id; String nickname; String avatarUrl; }`
  - `BoardCommentCountVO { Long taskId; long cnt; }`
  - `BoardCommentMapper.countByTaskIds(@Param("taskIds") List<Long> taskIds)`
  - `ResultCode.BOARD_TASK_NOT_FOUND(8014, "看板任务不存在")`
- Consumes: `TeamAccessService.requireProject(Long, Role) -> Project`、`UserMapper.selectBatchIds(Collection)`。

- [ ] **Step 1: 写失败测试**

```java
@ExtendWith(MockitoExtension.class)
@DisplayName("看板任务服务")
class BoardTaskServiceImplTest {
    private static final Long PROJECT_ID = 100L;
    private static final Long TEAM_ID = 10L;

    @Mock BoardTaskMapper taskMapper;
    @Mock BoardCommentMapper commentMapper;
    @Mock UserMapper userMapper;
    @Mock TeamAccessService teamAccessService;
    private BoardTaskServiceImpl service;

    @Test
    @DisplayName("列表始终返回四个固定状态键")
    void listGrouped_returnsFixedKeysEvenWhenEmpty() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER)).thenReturn(project());
        when(taskMapper.selectList(any())).thenReturn(List.of());
        var result = service.listGrouped(PROJECT_ID);
        assertThat(result.keySet()).containsExactly("todo", "in_progress", "review", "done");
        assertThat(result.values()).allMatch(List::isEmpty);
    }

    @Test
    @DisplayName("同列按 position 再按 id 升序")
    void listGrouped_sortsByPositionThenId() {
        // 输入置乱：todo: id=2/position=1000, id=1/position=1000, id=3/position=2000
        // 断言返回顺序 id = [1, 2, 3]
    }

    @Test
    @DisplayName("填充负责人、创建者、评论数与子任务数")
    void listGrouped_mapsUsersAndCounts() {
        // 任务 A(position 1000, assignee 7) + 子任务 A2(parent=A)；
        // commentMapper 返回 A->2；断言 A.assignee.id=7、subtaskCount=1、commentCount=2
    }

    @Test
    @DisplayName("跨团队项目返回 8002")
    void listGrouped_rejectsCrossTeamProject() {
        when(teamAccessService.requireProject(PROJECT_ID, Role.VIEWER))
                .thenThrow(new BusinessException(ResultCode.TEAM_FORBIDDEN));
        assertThatThrownBy(() -> service.listGrouped(PROJECT_ID))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo(8002);
    }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 编译失败（类不存在）。

- [ ] **Step 3: 实现实体、Mapper、VO 与列表服务**

`BoardTaskServiceImpl.listGrouped` 流程：`requireProject(projectId, VIEWER)` → 查询项目全部任务 `orderByAsc(BoardTask::getPosition, BoardTask::getId)` → 内存统计子任务数（`parentTaskId != null`）→ 任务 ID 非空时调用 `countByTaskIds` → 批量加载 assignee/createdBy 用户 → 按固定顺序 `todo/in_progress/review/done` 分组。

`BoardTask` 中可被清空的可编辑字段必须加 `@TableField(updateStrategy = FieldStrategy.ALWAYS)`：`description`、`assigneeId`、`dueDate`、`parentTaskId`、`relatedReportId`、`relatedPersonaId`、`relatedCompetitorId`、`completedAt`。否则 MyBatis-Plus 默认 NOT_NULL 策略会跳过 null，导致「清空」失效。

`BoardCommentMapper` 方法：

```java
@Select("<script>SELECT task_id AS taskId, COUNT(*) AS cnt FROM board_comments " +
        "WHERE task_id IN <foreach collection='taskIds' item='id' open='(' separator=',' close=')'>#{id}</foreach> " +
        "GROUP BY task_id</script>")
List<BoardCommentCountVO> countByTaskIds(@Param("taskIds") List<Long> taskIds);
```

Controller：`GET /api/v2/board/tasks?projectId=`，返回 `Result<Map<String,List<BoardTaskVO>>>`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 4 tests PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/main/java/com/marketai/backend/common/ResultCode.java backend/src/test/java/com/marketai/backend/board/BoardTaskServiceImplTest.java
git commit -m "feat(board): 增加看板任务查询与分组接口"
```

---

### Task 3: 创建与更新任务（含校验与活动事件）

**Files:**
- Modify: `board/service/BoardTaskService.java`、`board/service/impl/BoardTaskServiceImpl.java`、`board/controller/BoardTaskController.java`
- Create: `board/dto/CreateBoardTaskRequest.java`、`board/dto/UpdateBoardTaskRequest.java`、`board/support/BoardTaskValues.java`
- Create: `board/event/BoardActivityEvent.java`、`board/event/BoardActivityPublisher.java`
- Modify: `BoardTaskServiceImplTest.java`

**Interfaces:**
- Produces:
  - `BoardTaskVO BoardTaskService.create(Long userId, CreateBoardTaskRequest req)`
  - `BoardTaskVO BoardTaskService.update(Long userId, Long taskId, UpdateBoardTaskRequest req)`
  - `BoardActivityPublisher.publish(BoardActivityEvent event)`（`@Component`，内部调用 `ApplicationEventPublisher`）
  - `BoardActivityEvent` 字段：`Long teamId, projectId, actorUserId, entityId; String actorType, action, entityType, wsType, mentionExcerpt; Map<String,Object> metadata; Object payload; List<Long> mentionedUserIds;`，使用 Lombok `@Builder`。
  - `BoardTaskValues.STATUSES/CATEGORIES/PRIORITIES` 为 `Set<String>`，以及 `static void validateOrThrow(String status, String category, String priority)`（非法值抛 `PARAM_ERROR`）。
- Consumes: `BoardActivityPublisher`、`TeamAccessService`、`ProjectMapper/ReportMapper/PersonaMapper/CompetitorMapper/TeamMemberMapper/UserMapper`。

- [ ] **Step 1: 写失败测试（追加到 BoardTaskServiceImplTest）**

```java
@Test void create_defaultsAndAppendsPosition() {
    // project(team 10)；同列最大 position=2000；请求 status/category/priority 均为 null
    // 断言 insert 的 status=todo/category=research/priority=normal/position=3000
    // 断言 publish 的 action=created、wsType=task_created、entityId=返回 VO.id
}
@Test void create_rejectsNonMemberAssignee() {
    // assigneeId=99，teamMemberMapper 查不到；断言 BusinessException code=8003
}
@Test void create_rejectsParentFromAnotherProject() {
    // parentTaskId 指向别的项目任务；断言 PARAM_ERROR(400)
}
@Test void create_rejectsRelatedReportOfAnotherTeam() {
    // report.teamId != project.teamId；断言 8002
}
@Test void create_setsCompletedAtWhenDone() {
    // status=done；断言 insert.completedAt != null
}
@Test void update_replacesAllEditableFieldsAndClearsNulls() {
    // 原任务 description/assignee/dueDate 有值，请求这些字段为 null
    // 断言 updateById 的实体这些字段为 null；title/status/category/priority 为新值
}
@Test void update_nullableFieldsUseAlwaysUpdateStrategy() {
    // 用 TableInfoHelper 初始化 BoardTask，断言 description/assigneeId/dueDate/
    // parentTaskId/relatedReportId/relatedPersonaId/relatedCompetitorId/completedAt
    // 的 updateStrategy 均为 FieldStrategy.ALWAYS
}
@Test void update_toDoneSetsCompletedAtAndPublishesCompleted() {
    // old=in_progress, new=done；断言 completedAt 非空、action=completed、wsType=task_updated
}
@Test void update_leavingDoneClearsCompletedAt() {
    // old=done, new=review；断言 completedAt=null
}
@Test void update_missingTaskReturns8014() {
    // taskMapper.selectById -> null；断言 code=8014
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 失败（方法不存在或断言失败）。

- [ ] **Step 3: 实现 DTO、校验、创建/更新与事件发布**

- `CreateBoardTaskRequest`：`@NotNull projectId`、`@NotBlank @Size(max=200) title`，status/category/priority 可空，`Boolean aiAssisted`，其余可空。
- `UpdateBoardTaskRequest`：全量更新，`@NotBlank title/status/category/priority`、`@NotNull aiAssisted`，其余可空（null 即清空）。
- 校验顺序：`requireProject` → 枚举校验 → 父任务（同项目且父任务自身无父任务）→ 负责人 active 成员（8003）→ 关联资源（报告 7001/8002、画像 4001/8002、竞品 5001/8002）。
- `create`：position = 同项目同状态最大 position + 1000（无记录为 1000）；status=done 时 `completedAt=now`。
- `update`：按全量覆盖写回（`updateById`，依赖 Task 2 的 `FieldStrategy.ALWAYS` 使 null 真正落库）；状态进入 done 写 `completedAt`，离开 done 清空；`action` 优先级：进入 done → `completed`，负责人变化 → `assigned`，其余 → `updated`；`wsType` 统一 `task_updated`。
- 事件 metadata 至少包含 `title`、`status`、`oldStatus/newStatus`（如变化）。
- Controller `POST /api/v2/board/tasks` 与 `PUT /api/v2/board/tasks/{id}` 加 `@RequireRole(Role.EDITOR)`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 13 tests PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/test/java/com/marketai/backend/board/BoardTaskServiceImplTest.java
git commit -m "feat(board): 支持创建与更新看板任务"
```

---

### Task 4: 移动任务（乐观锁、中值排序、重排）

**Files:**
- Modify: `board/service/BoardTaskService.java`、`impl/BoardTaskServiceImpl.java`、`controller/BoardTaskController.java`
- Create: `board/dto/MoveBoardTaskRequest.java`、`board/vo/MoveTaskResultVO.java`
- Modify: `BoardTaskServiceImplTest.java`

**Interfaces:**
- Produces: `MoveTaskResultVO BoardTaskService.move(Long userId, Long taskId, MoveBoardTaskRequest req)`；`MoveTaskResultVO { BoardTaskVO task; boolean rebalanced; }`
- Request：`@NotBlank newStatus/oldStatus`、`@NotNull newPosition/oldPosition`；`newPosition` 是目标列 0 基索引，`oldPosition` 是持久化 position。
- Consumes: Task 3 的 VO 映射与 `BoardActivityPublisher`。

- [ ] **Step 1: 写失败测试**

```java
@Test void move_toEmptyColumnUses1000() { /* 目标列无任务 -> position=1000, rebalanced=false */ }
@Test void move_toEndAdds1000() { /* 目标列最后 position=3000 -> 4000 */ }
@Test void move_betweenTwoTasksUsesMidpoint() { /* 1000 与 2000 之间 -> 1500 */ }
@Test void move_whenGapTooSmallRebalancesColumn() {
    // 目标列 position = 1000, 1001；插入中间
    // 断言目标列最终 position = 1000,2000,3000；rebalanced=true；返回 task.position 为新值
}
@Test void move_rejectsStaleOldStatus() { /* DB=in_progress，请求 oldStatus=todo -> 8015 */ }
@Test void move_rejectsStaleOldPosition() { /* DB position=1000，请求 2000 -> 8015 */ }
@Test void move_intoDoneSetsCompletedAt() { /* completedAt 非空，action=completed */ }
@Test void move_outOfDoneClearsCompletedAt() { /* completedAt=null，action=moved */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 失败。

- [ ] **Step 3: 实现 move**

算法（目标列任务先排除移动任务，按 position,id 排序）：

1. `index = clamp(req.newPosition, 0, column.size)`。
2. 空列 → 1000；末尾 → `prev.position + 1000`；首位 → 若 `next.position > 1000` 取 `next.position - 1000`，否则重排；中间 → `mid = prev + (next - prev) / 2`，若 `mid <= prev` 重排。
3. 重排：把移动任务插入目标列后，按顺序写 `1000, 2000, ...`，返回 `rebalanced=true`。
4. 乐观锁先比对 DB 的 `status/position` 与 `oldStatus/oldPosition`，不一致抛 `BOARD_TASK_CONFLICT(8015)`。
5. 进入 done 写 `completedAt`，离开 done 清空；`action`：进入 done → `completed`，否则 `moved`；`wsType=task_moved`；metadata 含 `oldStatus/newStatus`。
6. Controller `PUT /api/v2/board/tasks/{id}/move`，`@RequireRole(Role.EDITOR)`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest=BoardTaskServiceImplTest`
Expected: 21 tests PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/test/java/com/marketai/backend/board/BoardTaskServiceImplTest.java
git commit -m "feat(board): 实现任务移动与乐观锁排序"
```

---

### Task 5: 删除任务、评论与 @ 提及解析

**Files:**
- Modify: `board/service/BoardTaskService.java`、`impl/BoardTaskServiceImpl.java`、`controller/BoardTaskController.java`
- Create: `board/service/BoardCommentService.java`、`impl/BoardCommentServiceImpl.java`、`board/controller/BoardCommentController.java`
- Create: `board/dto/CreateCommentRequest.java`、`board/vo/BoardCommentVO.java`、`board/support/BoardMentionParser.java`
- Tests: `BoardCommentServiceImplTest.java`、`BoardMentionParserTest.java`，并修改 `BoardTaskServiceImplTest.java`

**Interfaces:**
- Produces:
  - `void BoardTaskService.delete(Long userId, Long taskId)`
  - `List<BoardCommentVO> BoardCommentService.list(Long taskId)`
  - `BoardCommentVO BoardCommentService.create(Long userId, Long taskId, CreateCommentRequest req)`
  - `List<Long> BoardMentionParser.parse(String content, List<TeamMember> members, Map<Long, User> users)`
  - `BoardCommentVO { Long id; Long taskId; BoardUserVO author; String content; List<BoardUserVO> mentionedUsers; LocalDateTime createdAt; LocalDateTime updatedAt; }`
- Consumes: `BoardActivityPublisher`、`TeamAccessService.requireProject`、`TeamMemberMapper`、`UserMapper`。

- [ ] **Step 1: 写失败测试**

```java
// BoardMentionParserTest
@Test void matchesNicknameAndEmail() { /* "@张三" 与 "@zhang@example.com" 均命中 */ }
@Test void doesNotMatchLongerNickname() { /* 成员 Ann；内容 "@Anna 你好" -> 空列表 */ }
@Test void ignoresNonMembersAndDuplicates() { /* 同一成员出现两次只返回一次；非成员不返回 */ }
@Test void ignoresAmbiguousEmailLocalPart() { /* 两个成员邮箱前缀都是 zhang -> 不按 "@zhang" 匹配 */ }

// BoardCommentServiceImplTest
@Test void createStoresRawMarkdownAndMentionIds() { /* content 原样保存；mentionedUsers 为 JSON 数组 */ }
@Test void createExcludesAuthorFromNotificationList() { /* 作者自提及时 stored 含作者，event.mentionedUserIds 不含作者 */ }
@Test void createPublishesCommentAndMentionEvents() { /* 两个事件：commented / mentioned */ }
@Test void listReturnsAscendingWithAuthor() { /* 按 created_at,id 升序 */ }
@Test void createRejectsCrossTeamTask() { /* 8002 */ }

// BoardTaskServiceImplTest
@Test void deleteUnparentsChildrenAndDeletesComments() { /* 验证 update children parent_task_id=null 与 commentMapper.delete */ }
@Test void deletePublishesDeletedEvent() { /* action=deleted, wsType=task_deleted */ }
@Test void deleteMissingTaskReturns8014() { }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='BoardMentionParserTest,BoardCommentServiceImplTest,BoardTaskServiceImplTest'`
Expected: 失败。

- [ ] **Step 3: 实现**

- `BoardMentionParser`：对每个 active 成员构造 `@nickname`、`@email` 两个候选；边界正则 `Pattern.quote(token) + "(?![\\p{L}\\p{N}_@.-])"`，`CASE_INSENSITIVE`；邮箱本地部分只有在团队内唯一时才作为候选 `@localPart`。
- `BoardCommentServiceImpl.create`：`requireProject(task.projectId, EDITOR)` → trim 后 1–5000 字 → 解析提及 → `mentioned_users` 写 JSON（去重、含作者）→ 插入 → 返回 VO → 发布 `comment_added`（action=commented）与（非空时）`mention` 事件（action=mentioned、`mentionedUserIds` 排除作者、`mentionExcerpt` 为 stripped 后前 100 字）。
- `list`：`requireProject(VIEWER)`，按 `created_at,id` 升序，批量补作者与提及用户。
- `delete`：`requireProject(EDITOR)` → 评论删除 → 子任务 `parent_task_id=NULL` → 删除任务 → 发布 deleted。
- Controller：`GET/POST /api/v2/board/tasks/{taskId}/comments`；POST 加 `@RequireRole(Role.EDITOR)`；`DELETE /api/v2/board/tasks/{id}` 加 `@RequireRole(Role.EDITOR)`。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='BoardMentionParserTest,BoardCommentServiceImplTest,BoardTaskServiceImplTest'`
Expected: 全部 PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/test/java/com/marketai/backend/board
git commit -m "feat(board): 增加任务删除、评论与提及解析"
```

---

### Task 6: 活动流落库、异步监听与查询接口

**Files:**
- Create: `board/entity/ActivityLog.java`、`board/mapper/ActivityLogMapper.java`、`board/vo/ActivityLogVO.java`
- Create: `board/service/ActivityService.java`、`impl/ActivityServiceImpl.java`、`board/controller/ActivityController.java`
- Create: `board/listener/BoardActivityListener.java`、`config/BoardAsyncConfig.java`
- Test: `backend/src/test/java/com/marketai/backend/board/ActivityServiceImplTest.java`、`BoardActivityListenerTest.java`

**Interfaces:**
- Produces:
  - `ActivityLogVO ActivityService.record(BoardActivityEvent event)`
  - `List<ActivityLogVO> ActivityService.list(Long teamId, int limit, Long beforeId, String entityType, Long entityId)`
  - `ActivityLogVO { Long id; Long teamId; Long actorId; BoardUserVO actor; String actorType; String action; String entityType; Long entityId; Map<String,Object> metadata; LocalDateTime createdAt; }`
  - `ActivityLogMapper.selectFeed(Long teamId, String entityType, Long entityId, Long beforeId, int limit)`
  - `BoardActivityListener.onBoardActivity(BoardActivityEvent event)`
- Consumes: `ApplicationEventPublisher`（由 Publisher 调用）、`UserMapper`、`ObjectMapper`、`TeamAccessService.requireTeamRole`。

- [ ] **Step 1: 写失败测试**

```java
@Test void recordMapsFieldsAndSerializesMetadata() { /* metadata={oldStatus:"todo"} 落库为 JSON 字符串；action/entity 原样 */ }
@Test void recordDefaultsActorTypeToUser() { /* event.actorType=null -> user */ }
@Test void listClampsLimitAndDefaultsTo20() { /* limit=0 -> 1；limit=500 -> 100；缺省 -> 20 */ }
@Test void listPassesCursorAndEntityFilters() { /* verify selectFeed(teamId,"task",5L,99L,20) */ }
@Test void listRejectsCrossTeam() { /* requireTeamRole 抛 8002 -> 透传 */ }
@Test void listenerSwallowsRecordFailure() { /* activityService.record 抛异常时 onBoardActivity 不抛出 */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='ActivityServiceImplTest,BoardActivityListenerTest'`
Expected: 失败。

- [ ] **Step 3: 实现**

- `ActivityLogMapper.selectFeed` 使用 `@Select` 的 `<script>` 动态 SQL（不要用 `#{param} IS NULL`，避免 MyBatis 对 null 参数的类型推断问题）：

```java
@Select("<script>SELECT * FROM activity_logs WHERE team_id=#{teamId} " +
        "<if test='beforeId != null'>AND id &lt; #{beforeId} </if>" +
        "<if test='entityType != null'>AND entity_type=#{entityType} </if>" +
        "<if test='entityId != null'>AND entity_id=#{entityId} </if>" +
        "ORDER BY id DESC LIMIT #{limit}</script>")
List<ActivityLog> selectFeed(@Param("teamId") Long teamId,
                             @Param("entityType") String entityType,
                             @Param("entityId") Long entityId,
                             @Param("beforeId") Long beforeId,
                             @Param("limit") int limit);
```
- `ActivityServiceImpl.record`：默认 `entityType="task"`、`actorType="user"`；metadata 用 ObjectMapper 序列化，失败记 WARN 存 null；插入后批量解析 actor 返回 VO。
- `list`：`requireTeamRole(teamId, VIEWER)` → limit 截断 1–100（默认 20）→ 查询 → 批量 actor → 解析 metadata 为 Map（失败返回空 Map）。
- `BoardAsyncConfig`：`@EnableAsync`，Bean `boardAsyncExecutor` 使用 `SimpleAsyncTaskExecutor("board-")` + `setVirtualThreads(true)`，返回 `AsyncTaskExecutor`。
- `BoardActivityListener`：`@Async("boardAsyncExecutor")` + `@TransactionalEventListener(phase=AFTER_COMMIT, fallbackExecution=true)`；调用 `activityService.record(event)`；本任务只记录，先不广播；整体 try/catch 记 ERROR。
- `ActivityController`：`GET /api/v2/activities`，参数 `teamId`（必填）、`limit`（默认 20）、`beforeId`、`entityType`、`entityId`；返回 `Result<Map<String,Object>>`，包含 `items` 与 `hasMore`（`items.size() == limit`）。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='ActivityServiceImplTest,BoardActivityListenerTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/main/java/com/marketai/backend/config/BoardAsyncConfig.java backend/src/test/java/com/marketai/backend/board
git commit -m "feat(board): 异步写入活动流并提供查询接口"
```

---

### Task 7: 看板 WebSocket 协作

**Files:**
- Create: `board/ws/BoardWebSocketHandler.java`、`board/ws/BoardHandshakeInterceptor.java`
- Modify: `ai/datasource/ws/WebSocketConfig.java`、`board/listener/BoardActivityListener.java`、`BoardActivityListenerTest.java`
- Tests: `backend/src/test/java/com/marketai/backend/board/BoardHandshakeInterceptorTest.java`、`BoardWebSocketHandlerTest.java`

**Interfaces:**
- Produces:
  - `void BoardWebSocketHandler.broadcast(Long projectId, Map<String,Object> message)`
  - `void BoardWebSocketHandler.broadcastMention(Long projectId, List<Long> userIds, Map<String,Object> message)`
  - `BoardHandshakeInterceptor.ATTR_PROJECT_ID`、`ATTR_TEAM_ID`
  - WS 消息结构：`{ type, actorId, data, activity, timestamp }`；mention 消息 `{ type:"mention", actorId, data:{taskId,title,excerpt}, timestamp }`
- Consumes: `WebSocketAuthInterceptor.ATTR_USER_ID`、`ProjectMapper`、`TeamMemberMapper`、`ObjectMapper`。

- [ ] **Step 1: 写失败测试**

```java
// BoardHandshakeInterceptorTest
@Test void rejectsWithoutAuthenticatedUser() { /* attrs 无 userId -> false */ }
@Test void rejectsUnknownProject() { /* projectMapper null -> false */ }
@Test void rejectsNonMember() { /* teamMemberMapper 查不到 active -> false */ }
@Test void acceptsMemberAndWritesAttributes() { /* attrs 含 projectId/teamId */ }
@Test void rejectsMalformedPath() { /* /ws/board/abc -> false */ }

// BoardWebSocketHandlerTest
@Test void broadcastOnlyToProjectAndActiveMembers() {
    // 项目 100 两个会话：user 1(成员)、user 2(非成员)；项目 200 一个会话 user 1
    // 断言只有项目 100 + user 1 收到
}
@Test void broadcastSkipsRemovedMembers() {
    // 握手后成员被移除：teamMemberMapper 只返回 user 3；user 1 会话不再收到
}
@Test void broadcastMentionTargetsOnlyMentionedUsers() { /* user 1、2 提及；3 不收到 */ }
@Test void sendFailureRemovesSession() { /* sendMessage 抛异常后不再保留 */ }

// BoardActivityListenerTest（本任务新增）
@Test void listenerBroadcastsRecordedActivity() { /* record 返回 VO 后调用 broadcast，message.type=wsType */ }
@Test void listenerSendsMentionToMentionedUsers() { /* action=mentioned 时调用 broadcastMention，不调用普通 broadcast */ }
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd backend && mvn test -Dtest='BoardHandshakeInterceptorTest,BoardWebSocketHandlerTest'`
Expected: 失败。

- [ ] **Step 3: 实现**

- `BoardHandshakeInterceptor`：从 URI path 正则 `^/ws/board/(\\d+)$` 解析 projectId；复用 `WebSocketAuthInterceptor.ATTR_USER_ID`；项目不存在或用户不是 active 成员返回 false；成功写入 `projectId/teamId`。
- `BoardWebSocketHandler`：`Map<Long, Set<WebSocketSession>>` 按 projectId 分组；`afterConnectionEstablished` 读取属性并注册，`afterConnectionClosed` 移除；广播前查询团队 active 成员集合，只发给成员会话；mention 再按 userIds 过滤；发送失败移除会话。
- `WebSocketConfig` 注册：

```java
registry.addHandler(boardWebSocketHandler, "/ws/board/**")
        .addInterceptors(webSocketAuthInterceptor, boardHandshakeInterceptor)
        .setAllowedOriginPatterns("*");
```

- `BoardActivityListener` 在 `record` 成功后组装消息并广播：普通事件 `type=wsType`、`activity=VO`；mention 事件调用 `broadcastMention`。广播失败只记日志。

- [ ] **Step 4: 运行测试确认通过**

Run: `cd backend && mvn test -Dtest='BoardHandshakeInterceptorTest,BoardWebSocketHandlerTest,BoardActivityListenerTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/java/com/marketai/backend/board backend/src/main/java/com/marketai/backend/ai/datasource/ws/WebSocketConfig.java backend/src/test/java/com/marketai/backend/board
git commit -m "feat(board): 增加看板 WebSocket 实时协作"
```

---

### Task 8: 前端类型、API、useBoard 与看板页

**Files:**
- Create: `frontend/src/types/board.ts`、`frontend/src/api/board.ts`、`frontend/src/composables/useBoard.ts`
- Create: `frontend/src/views/board/BoardView.vue`、`components/board/BoardColumn.vue`、`TaskCard.vue`、`CreateTaskModal.vue`
- Modify: `frontend/src/router/index.ts`、`layouts/MainLayout.vue`、`views/ProjectDetailView.vue`

**Interfaces:**
- Produces:
  - `boardApi.listTasks(projectId)`, `createTask(data)`, `updateTask(id,data)`, `moveTask(id,data)`, `deleteTask(id)`, `listComments(taskId)`, `createComment(taskId,{content})`, `listActivities(params)`
  - `useBoard(projectId: Ref<number>)` 返回 `{ columns, members, activities, loading, hasMoreActivities, load, loadMembers, loadActivities, loadMoreActivities, createTask, updateTask, deleteTask, moveTask, connect, disconnect, findTask }`
  - 路由 `/projects/:id/board`，名称 `project-board`。
- Consumes: `v2get/v2post/v2put/v2del`、`useTeamStore().members/fetchMembers`、`useUserStore().userInfo`。

- [ ] **Step 1: 实现类型与 API**

`types/board.ts`：

```ts
export type BoardStatus = 'todo' | 'in_progress' | 'review' | 'done'
export type BoardCategory = 'research' | 'competitor' | 'persona' | 'strategy' | 'report' | 'tech' | 'custom'
export type BoardPriority = 'low' | 'normal' | 'high' | 'urgent'
export interface BoardUser { id: number; nickname: string | null; avatarUrl: string | null }
export interface BoardTask { id: number; projectId: number; parentTaskId: number | null; title: string; description: string | null; status: BoardStatus; category: BoardCategory; priority: BoardPriority; assignee: BoardUser | null; createdBy: BoardUser | null; dueDate: string | null; position: number; aiAssisted: boolean; relatedReportId: number | null; relatedPersonaId: number | null; relatedCompetitorId: number | null; completedAt: string | null; createdAt: string; updatedAt: string; commentCount: number; subtaskCount: number }
export type BoardGroup = Record<BoardStatus, BoardTask[]>
export interface BoardComment { id: number; taskId: number; author: BoardUser; content: string; mentionedUsers: BoardUser[]; createdAt: string; updatedAt: string }
export interface ActivityLog { id: number; teamId: number; actorId: number | null; actor: BoardUser | null; actorType: 'user' | 'ai' | 'system'; action: string; entityType: string; entityId: number; metadata: Record<string, unknown>; createdAt: string }
export interface MoveTaskRequest { newStatus: BoardStatus; newPosition: number; oldStatus: BoardStatus; oldPosition: number }
export interface MoveTaskResult { task: BoardTask; rebalanced: boolean }
```

`api/board.ts`：listTasks 返回 `BoardGroup`；listActivities 参数 `{ teamId, limit?, beforeId?, entityType?, entityId? }` 返回 `{ items: ActivityLog[]; hasMore: boolean }`。

- [ ] **Step 2: 实现 useBoard**

- `load()`：`boardApi.listTasks`；失败 toast。
- `createTask`：创建后按 position 插入对应列。
- `updateTask`：替换任务；若 status 变化则迁移列。
- `deleteTask`：移除。
- `moveTask(task, newStatus, newIndex)`：保存快照（`structuredClone(columns.value)`）→ 本地迁移并重排 → 计算 `newPosition`（目标列邻居中值，见下）→ 调 API → 成功用返回 task 替换；`rebalanced` 为 true 时 `await load()`；失败恢复快照、toast「任务已被其他成员移动」并 `await load()`。
- 本地 position 计算：目标列排除自身后取前后邻居，`prev+1000`、`next-1000`、中值，间隙不足传 `prev+1`（服务端会重排）。
- `connect(projectId)`：token 读取 `localStorage.getItem('marketai_token')`，URL `${ws|wss}://${location.host}/ws/board/${projectId}?token=`，`useWebSocket` 自动重连；`onMessage` 解析 JSON。
- 消息处理：`actorId === 当前用户` 时跳过任务状态变更；`task_created` 插入、`task_updated/task_moved` 按 position 重排替换、`task_deleted` 移除、`comment_added` 递增 `commentCount`、`mention` 弹 `toast.info`；所有消息带 `activity` 时前插到 `activities` 并去重。
- `disconnect()`：组件卸载时关闭。

- [ ] **Step 3: 实现页面与拖拽**

- `BoardView.vue`：顶部项目名（`useProjectStore().fetchDetail`）、成员头像组（`teamStore.ensureReady()` 后 `fetchMembers(currentTeam.id)` 取 active 成员）、活动流按钮（本任务先占位）、新增任务按钮；`lg` 四列，`<lg` 单列 + 底部 tab（本任务先做 `<lg` 隐藏三列与 tab 基础结构）。
- `BoardColumn.vue`：`defineModel<BoardTask[]>('tasks')`，`VueDraggable` `group="board"`、`animation=150`、拖拽 class 放大/阴影/半透明；空列虚线占位；`@end` 计算 taskId/from/to/newIndex 后 emit `move`；卡片点击 emit `open`。
- `TaskCard.vue`：左侧 4px 优先级色条（urgent 红/high 橙/normal 蓝/low 灰）、分类标签色、标题、描述摘要（剥 HTML + 截断 80 字）、负责人头像、截止日期（逾期红）、评论数、子任务数、AI sparkle。
- `CreateTaskModal.vue`：标题、描述 textarea、状态、分类、优先级、负责人（active 成员）、截止日期；提交调用 `createTask`。
- 路由与导航：`router/index.ts` 增加 `/projects/:id/board`；`MainLayout.vue` 子模块导航加「看板」；`ProjectDetailView.vue` features 加看板卡片。

- [ ] **Step 4: 构建验证**

Run: `cd frontend && npm run build`
Expected: 退出码 0。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/types/board.ts frontend/src/api/board.ts frontend/src/composables/useBoard.ts frontend/src/views/board frontend/src/components/board frontend/src/router/index.ts frontend/src/layouts/MainLayout.vue frontend/src/views/ProjectDetailView.vue
git commit -m "feat(board): 增加看板页面、拖拽与实时同步"
```

---

### Task 9: 任务详情抽屉、富文本描述、评论与 @ 提及

**Files:**
- Create: `frontend/src/components/board/TaskDetailDrawer.vue`、`MentionInput.vue`、`CommentItem.vue`
- Modify: `frontend/src/views/board/BoardView.vue`、`frontend/src/composables/useBoard.ts`、`frontend/package.json`
- Test: 手工验证 XSS 与富文本保存

**Interfaces:**
- Produces:
  - `TaskDetailDrawer` props `{ task: BoardTask | null; members: BoardUser[]; projectId: number }`，emits `close`、`updated`、`deleted`
  - `MentionInput` props `{ modelValue: string; members: BoardUser[] }`，emits `update:modelValue`
  - `CommentItem` props `{ comment: BoardComment }`
- Consumes: Task 8 的 `useBoard`、`boardApi.listComments/createComment/updateTask/deleteTask`、`marked`、`DOMPurify`、TipTap。

- [ ] **Step 1: 安装依赖**

```bash
cd frontend && npm install marked dompurify
```

Expected：`package.json` 出现 `marked`、`dompurify`。

- [ ] **Step 2: 实现详情抽屉**

- 宽度 480px，`<lg` 全屏；遮罩点击关闭。
- 标题输入框失焦保存；描述 TipTap（`StarterKit.configure({ undoRedo: false })`）800ms 防抖保存；关闭前 flush。
- 字段编辑：状态、分类、优先级、负责人、截止日期、AI 辅助；每次变更提交完整可编辑字段（`updateTask` 全量请求）。
- 关联资源：报告下拉来自 `reportApi.list({ projectId, size: 100 })`；画像 `personaApi.listByProject(projectId)`；竞品 `competitorApi.listByProject(projectId)`；显示为可点击链接。
- 子任务：列出 `parentTaskId === task.id` 的任务，提供「添加子任务」（调用 `createTask` 并带 `parentTaskId`）。
- 评论区：时间线 + `MentionInput` + 提交；`CommentItem` 用 `marked.parse` 后 `DOMPurify.sanitize` 再 `v-html`；`@昵称` 高亮在净化后的 DOM 上遍历**文本节点**包裹 `<span class="text-blue-600">`，不得对整段 HTML 字符串做正则替换（避免替换到属性）。
- 活动历史：调用 `boardApi.listActivities({ teamId: currentTeam.id, entityType: 'task', entityId: task.id, limit: 20 })` 简单列表（完整 ActivityFeed 留给 Task 10）。
- 删除按钮：`confirm` 后调用 `deleteTask`，成功 emit `deleted` 并关闭；仅 `canEditContent` 显示编辑/删除。

- [ ] **Step 3: 接入 BoardView**

点击卡片打开抽屉；抽屉更新后替换列表中的任务；删除后关闭；移动端通过抽屉状态选择改状态。

- [ ] **Step 4: 构建与 XSS 验证**

Run: `cd frontend && npm run build`
Expected: 退出码 0。

手工验证：在评论中输入 `<img src=x onerror=alert(1)>` 并提交，页面显示为文本/被移除的图片，控制台无 alert；输入 `**加粗**` 显示加粗；`@成员` 高亮且被提及者在线时收到提示。

- [ ] **Step 5: Commit**

```bash
git add frontend/package.json frontend/package-lock.json frontend/src/components/board frontend/src/composables/useBoard.ts frontend/src/views/board/BoardView.vue
git commit -m "feat(board): 增加任务详情、评论与提及输入"
```

---

### Task 10: 活动流组件与看板活动面板

**Files:**
- Create: `frontend/src/components/board/ActivityFeed.vue`
- Modify: `frontend/src/views/board/BoardView.vue`、`frontend/src/composables/useBoard.ts`、`frontend/src/components/board/TaskDetailDrawer.vue`

**Interfaces:**
- Produces: `ActivityFeed` props `{ activities: ActivityLog[]; loading?: boolean; hasMore?: boolean }`，emits `load-more`、`select`
- Consumes: `useBoard().activities/loadActivities/loadMoreActivities`；WS 消息中的 `activity`。

- [ ] **Step 1: 实现 ActivityFeed**

- 列表项：actor 图标（user 头像 / ai `SparklesIcon` / system `Cog6ToothIcon`）、动作文案（created→创建了任务、moved→移动了任务…）、相对时间（dayjs `fromNow`，需 `dayjs/plugin/relativeTime` + `zh-cn`）。
- 点击：`entityType=task` emit taskId 打开抽屉；`report` 跳 `/reports/{id}/edit`；`persona/competitor` 跳项目对应页。
- 滚动到底部 emit `load-more`；空态提示「暂无活动」。

- [ ] **Step 2: 接入看板**

- 顶部「活动流」按钮打开右侧抽屉（宽 360px，移动端全屏），使用团队活动（`entityType/entityId` 不传）。
- 初始加载 20 条；`loadMoreActivities` 使用 `beforeId` 游标。
- WS `activity` 消息前插并去重（按 id）。

- [ ] **Step 3: 抽屉内复用**

`TaskDetailDrawer` 的「活动历史」改为复用 `ActivityFeed`（加 `compact` 样式），数据仍为单任务查询。

- [ ] **Step 4: 构建验证**

Run: `cd frontend && npm run build`
Expected: 退出码 0。

- [ ] **Step 5: Commit**

```bash
git add frontend/src/components/board/ActivityFeed.vue frontend/src/views/board/BoardView.vue frontend/src/composables/useBoard.ts frontend/src/components/board/TaskDetailDrawer.vue
git commit -m "feat(board): 增加活动流面板与实时刷新"
```

---

### Task 11: 移动端适配、文档与全量验证

**Files:**
- Modify: `frontend/src/views/board/BoardView.vue`、`frontend/src/components/board/TaskDetailDrawer.vue`
- Modify: `CLAUDE.md`、`docs/02-database-schema.md`、`docs/03-api-design.md`、`README.md`

**Interfaces:**
- Consumes: Task 8–10 产出。

- [ ] **Step 1: 移动端适配**

- `useMediaQuery('(min-width: 1024px)')` 判断桌面/移动。
- 移动端：只渲染当前 `activeStatus` 一列；底部固定四 tab（待办/进行中/待审阅/已完成 + 数量）；禁用拖拽（`:disabled="isMobile"`），通过详情抽屉改状态；详情抽屉全屏。
- 抽屉内评论输入与字段在窄屏下不溢出。

- [ ] **Step 2: 更新文档**

- `CLAUDE.md` 新增「团队看板（2026-12-05）」章节：三张表、接口、权限、8014/8015、position 策略、WS 端点与消息类型、@ 提及轻量通知、迁移脚本。
- `docs/02-database-schema.md` 增加三张表结构。
- `docs/03-api-design.md` 增加 8 个接口与请求/响应示例（`code=0`）。
- `README.md` 功能列表加「团队看板」。

- [ ] **Step 3: 全量验证**

```bash
cd backend && mvn test
cd ../frontend && npm run build
```

Expected：后端全部测试 PASS（不低于 466 + 新增数）；前端构建退出码 0。

- [ ] **Step 4: 检查工作区**

```bash
git status --short
```

Expected：不包含 `backend/src/main/resources/application.yml`、`1.md`、`.superpowers/`、前端 `*.d.ts` 的改动进入本次提交；若存在则不要 add。

- [ ] **Step 5: Commit**

```bash
git add CLAUDE.md README.md docs/02-database-schema.md docs/03-api-design.md frontend/src/views/board/BoardView.vue frontend/src/components/board/TaskDetailDrawer.vue
git commit -m "docs(board): 补充看板文档并完成移动端适配"
```
