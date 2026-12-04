# 团队协作与权限体系设计

> 状态：待确认 | 日期：2026-12-04 | 范围：后端 + 前端

## 1. 意图与目标

把 MarketAI 从“每个用户只看自己的数据”升级为“团队共享工作区”：用户可属于多个团队、按角色协作、通过邀请加入团队；项目、报告、AI 分析结果都归属团队，切换团队后看到对应数据。

**本阶段目标**

- 新增 `teams`、`team_members`、`team_invitations`；`projects`、`reports` 增加 `team_id`。
- 每个现有用户迁移出一个默认团队（`{nickname}的团队`），现有项目/报告归入该团队，用户为 admin。
- 新增团队上下文：`X-Team-Id` / Redis `active_team:{userId}` / `TeamContextHolder` / `TeamSecurityFilter`。
- 角色：`admin`（团队管理、删除项目、修改设置）、`editor`（创建/编辑项目、报告、AI 任务）、`viewer`（只读 + 导出；评论能力留到后续）。
- 全部现有资源按团队隔离：项目、报告、Dashboard、洞察、画像、竞品、分析任务、报告导出/分享。
- 团队管理：创建、切换、邀请、接受、撤销、改角色、移除、退出；邀请 7 天有效，邮件可选配置。
- 前端：团队状态、Header 团队切换、`/team/settings`、成员管理、邀请弹窗、`/invitation/accept`、`usePermission`。
- 切换团队后所有列表重新加载（URL 不变）。

**非目标**

- `project_members` 项目级权限：本阶段所有团队成员对团队内项目有统一角色权限。
- `alert_rules`：仓库当前没有这张表，本阶段不创建；未来实现告警时再加 `team_id`。
- 评论/guest 评论写入：`viewer` 仅只读；guest 仍是现有单报告分享。
- 计费/套餐实际扣费：`plan` 只存 free/growth/enterprise，前端计费 Tab 占位。
- 团队删除、所有权转让：无接口；owner 不能退出团队（见 5.3）。
- 全局管理员（`marketai.admin.emails`）与团队 admin 是两套概念；数据源、LLM 等全局能力保持现状。

**反面目标**

- 只在前端隐藏按钮，后端仍按 `user_id` 放行。
- 切换团队后仍看到上一个团队的项目/报告。
- 邀请链接可被任意邮箱账号接受。
- owner 被移除/降级，团队出现无主状态。
- 迁移脚本重复执行产生重复默认团队。

## 2. 现状与约束

- 当前所有资源按 `user_id` 隔离：
  - `ProjectServiceImpl` 的 `getAndCheckOwnership`；
  - `ReportServiceImpl`、`ReportExportService`、`ShareLinkService` 检查 `report.user_id`；
  - `DashboardController`、`InsightServiceImpl`、`PersonaServiceImpl`、`CompetitorServiceImpl` 检查 `project.user_id`；
  - `AnalysisTask` 用 `user_id` 校验任务归属。
- `projects`/`reports` 已有 `user_id`（创建者）；本阶段保留作为审计字段，新增 `team_id` 作为归属。
- `personas`/`competitors`/`insight_reports`/`trend_data`/`analysis_tasks` 通过 `project_id` 间接归属团队，不新增 `team_id`。
- `data_sources`/`data_source_user_config`/`report_templates` 是全局配置；不按团队隔离。
- 没有邮件依赖/SMTP 配置；没有 `alert_rules` 表。
- 现有测试 350 个，大量 Service 测试直接调用 Service，需要补团队上下文。
- 现有前端已有 `user`/`project`/`app` stores；MainLayout Header 需要插入团队切换。

## 3. 实现方式（已选定）

**TeamContext + TeamAccessService**：

1. `TeamSecurityFilter` 在 JWT 认证之后运行：
   - 公开/非团队路径跳过；
   - 团队路径（`/api/v2/teams/{id}` 等）按路径 teamId 校验成员；
   - 资源路径读取 `X-Team-Id`，缺省用 Redis 激活团队，再缺省用首个 active 团队；
   - 校验 `team_members.status=active`，把 `{teamId, role}` 写入 `TeamContextHolder`；
   - `finally` 清理 ThreadLocal。
2. `TeamAccessService` 提供 `requireProject(projectId, minRole)`、`requireReport(reportId, minRole)`、`requireTeamRole(teamId, minRole)`；资源检查统一在这里。
3. `@RequireRole` + AOP 用于 Controller 方法级角色声明；Service 内部仍调用 `TeamAccessService` 作为第二道防线。
4. `projects`/`reports` 的 `team_id` 作为唯一归属；`user_id` 保留创建者。
5. 前端统一拦截器附加 `X-Team-Id`；切换团队调用 `window.location.reload()`（URL 不变），保证所有页面/列表重新加载。

## 4. 数据模型

### 4.1 `teams`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK | |
| name | VARCHAR(100) | NOT NULL | |
| description | TEXT | NULL | |
| owner_user_id | BIGINT | NOT NULL | 创建者/所有者 |
| plan | VARCHAR(20) | NOT NULL DEFAULT 'free' | free/growth/enterprise |
| brand_config | JSON | NULL | `{logo,primaryColor,watermark}` |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| updated_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP | |

索引/外键：`idx_teams_owner(owner_user_id)`；`fk_teams_owner → users(id) ON DELETE CASCADE`。

### 4.2 `team_members`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK | |
| team_id | BIGINT | NOT NULL | |
| user_id | BIGINT | NOT NULL | |
| role | VARCHAR(20) | NOT NULL | admin/editor/viewer |
| status | VARCHAR(20) | NOT NULL DEFAULT 'active' | active/invited/removed |
| joined_at | DATETIME | NULL | |
| invited_at | DATETIME | NULL | |
| removed_at | DATETIME | NULL | |

索引：`uk_team_members_team_user(team_id,user_id)`、`idx_team_members_user(user_id,status)`；FK team/user `ON DELETE CASCADE`。

- 邀请时如果邮箱对应已注册用户，创建/更新 `status=invited` 的成员行；未注册则只写 `team_invitations`。
- 接受邀请把 `invited`/`removed` 行激活为 `active`；移除改为 `removed`，保留审计。
- `GET /teams` 只返回 `active` 成员关系。

### 4.3 `team_invitations`

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT | PK | |
| team_id | BIGINT | NOT NULL | |
| email | VARCHAR(100) | NOT NULL | 受邀邮箱 |
| role | VARCHAR(20) | NOT NULL | admin/editor/viewer |
| token | VARCHAR(64) | NOT NULL, UNIQUE | 32-byte URL-safe |
| invited_by_user_id | BIGINT | NOT NULL | |
| status | VARCHAR(20) | NOT NULL DEFAULT 'pending' | pending/accepted/expired/revoked |
| expires_at | DATETIME | NOT NULL | 创建 + 7 天 |
| created_at | DATETIME | NOT NULL DEFAULT CURRENT_TIMESTAMP | |
| accepted_at | DATETIME | NULL | |

索引：`uk_team_invitations_token(token)`、`idx_team_invitations_team_status(team_id,status)`、`idx_team_invitations_email(email)`；FK team/user。

### 4.4 现有表变更

- `projects` 增加 `team_id BIGINT NOT NULL`，索引 `idx_projects_team`，FK `teams(id)`。
- `reports` 增加 `team_id BIGINT NOT NULL`，索引 `idx_reports_team`，FK `teams(id)`。
- `alert_rules` 不存在，本阶段无变更。
- `team_id` 加列顺序：先 nullable → 回填 → `MODIFY NOT NULL`；迁移脚本幂等。

## 5. 团队与权限规则

### 5.1 角色能力矩阵

| 操作 | viewer | editor | admin |
|---|---|---|---|
| 查看项目/报告/Dashboard/洞察/画像/竞品 | ✅ | ✅ | ✅ |
| 创建/编辑项目、关键词 | ❌ | ✅ | ✅ |
| 删除/归档项目 | ❌ | ❌ | ✅ |
| 创建/编辑/归档报告 | ❌ | ✅ | ✅ |
| 导出报告（读取型） | ✅ | ✅ | ✅ |
| 创建/更新/关闭分享 | ❌ | ✅ | ✅ |
| 创建/更新/删除画像、竞品、洞察任务 | ❌ | ✅ | ✅ |
| 查看任务状态/结果 | ✅ | ✅ | ✅ |
| 团队信息/品牌设置 | ❌ | ❌ | ✅ |
| 邀请/撤销/成员角色/移除 | ❌ | ❌ | ✅ |
| 切换团队/退出团队 | ✅（非 owner） | ✅（非 owner） | ✅（非 owner） |
| 计费占位 | 只读 | 只读 | 只读 |

- 权限层级 `ADMIN > EDITOR > VIEWER`；`@RequireRole(EDITOR)` 允许 editor/admin。
- 全局管理员（datasource/LLM）不自动成为团队 admin；团队权限只由 `team_members` 决定。

### 5.2 Owner / Admin 保护

- `owner_user_id` 对应用户始终为 `admin`，不可降级、不可移除、不可退出。
- 只有 owner 可以修改其他 admin 的角色/移除其他 admin；admin 可以管理 editor/viewer。
- 团队至少保留 owner 一个 admin；不存在“最后一个 admin”问题。
- 团队删除、所有权转让不在本阶段；owner 退出返回 8005。

### 5.3 成员与邀请

- 创建团队：创建者成为 owner + admin active；设置 Redis 激活团队；plan=free；brand_config={}。
- 邀请：admin；邮箱格式校验；角色 admin/editor/viewer；同一团队同一邮箱只保留一个 pending（旧的 revoke）。
- 邀请链接：`{inviteBaseUrl}?token=...`，7 天；邮件可选；响应始终返回链接。
- **批量邀请契约**：请求 1–20 个邮箱；整体 Bean Validation 只校验邮箱格式，格式错误整体 400；每个邮箱独立处理，返回 `List<InviteResultVO>`：`{email, success, invitationId?, inviteUrl?, errorCode?, errorMessage?}`。已 active 成员 → 该条 8011 失败；已 pending → 撤销旧邀请并生成新链接成功；已 removed → 允许重新邀请。
- 接受：需要登录；登录用户 email 必须与邀请 email 一致（忽略大小写）；已 active 成员直接标记 accepted；invited/removed 激活；新成员插入；设置激活团队。
- 撤销：admin；pending → revoked；对应 invited 成员行 → removed。
- 移除：admin；不能移除 owner；admin 不能移除同级 admin（owner 除外）；设置 removed、removed_at；清除该用户若激活团队等于本团队的 Redis。
- 角色修改：admin；不能修改 owner；admin 不能修改其他 admin（owner 除外）；目标必须是 active/invited 成员。
- 退出：非 owner；设置 removed；若 Redis active_team 指向该团队则删除 key。

## 6. 团队上下文

### 6.1 Redis 与 Header

- `active_team:{userId}` → teamId（String）。
- 前端拦截器在所有需要团队的请求带 `X-Team-Id`。
- `TeamSecurityFilter` 解析顺序：Header → Redis active → 用户首个 active 团队。
- Header 存在但不是 active 成员 → 8002；无任何团队 → 8010。
- `POST /api/v2/teams/{id}/switch` 校验成员后写 Redis 并返回团队。
- 创建团队/接受邀请也写 Redis。
- **传输语义**：团队鉴权失败统一按仓库约定返回 HTTP 200 + `Result.fail(8xxx, ...)`，不写真实 403，避免前端 `request.ts` 把 403 当成登录失效而清 token；只有 Spring Security 的未认证仍是 HTTP 401。

### 6.2 `TeamContextHolder`

```java
record TeamContext(Long userId, Long teamId, Role role) {}
static void set(TeamContext ctx);
static TeamContext get();
static Long currentTeamId();
static Role currentRole();
static void clear();
```

ThreadLocal；Filter `finally` 清理；异步 Consumer（Insight/Persona/Competitor `processTask`）不依赖上下文，直接用 task/project。

### 6.3 `TeamSecurityFilter`

- 位置：`JwtAuthenticationFilter` 之后。
- 跳过：`/api/v1/auth/**`、`/api/v2/teams`（GET/POST 列表/创建）、`/api/v2/invitations/**`、`/api/v2/share/**`、`/api/v2/reports/exports/*/download`、`/api/v2/datasources/**`（但 `/api/v2/datasources/custom/**` 需要团队）、`/api/v1/datasource/status`、`/api/v1/llm/**`、Swagger/Actuator/WS。
- 团队路径 `/api/v2/teams/{id}/**`：从路径取 teamId，校验 active 成员，写上下文；无 Header 要求。
- `POST /api/v2/teams/{id}/switch` 同样走团队路径。
- 其他 `/api/v1/**` 与 `/api/v2/reports/**` 资源路径：按 6.1 解析 teamId，校验成员，写上下文；无团队上下文返回 HTTP 200 + 8010。
- Filter 失败时注入 `HandlerExceptionResolver` 或直接写 `Result` JSON（HTTP 200），不要抛到 Servlet 容器变成 500。
- 资源级 `team_id` 检查由 `TeamAccessService` 完成；Filter 不按 URL 猜 project/report ID。
- 团队/资源不匹配统一 `8002 TEAM_FORBIDDEN`（不返回 2002/7002）；资源不存在仍 2001/7001。注意 `8002` 并不能隐藏资源存在性——调用方仍可通过 2001/7001 与 8002 的差异区分「不存在」和「属于其他团队」。

### 6.4 `@RequireRole` AOP

```java
@Target({METHOD, TYPE})
@Retention(RUNTIME)
public @interface RequireRole { Role value(); }
```

- 切点 `@annotation(RequireRole)`；读取 `TeamContextHolder`；`currentRole.rank >= required.rank`，否则 `BusinessException(8004)`（HTTP 200 envelope）。
- 无上下文/无认证 → 401（认证）或 8010（团队）。
- Controller 使用示例：`@RequireRole(Role.ADMIN)` 团队设置/邀请/成员管理；`@RequireRole(Role.EDITOR)` 创建/编辑项目、报告、AI 任务。

### 6.5 `TeamAccessService`

```java
TeamMember requireMember(Long teamId, Long userId);
TeamMember requireTeamRole(Long teamId, Role minRole);
Project requireProject(Long projectId, Role minRole);
Report requireReport(Long reportId, Role minRole);
```

- `requireProject`：project 不存在 2001；project.teamId 与当前上下文不一致 2002/8002；角色不足 8004。
- `requireReport`：报告不存在 7001；team 不一致 8002；角色不足 8004。
- Service 内部使用；Controller 注解做入口表达。

### 6.6 数据源/全局能力的团队边界

数据源配置是全局/用户级能力，不是团队资源，但其中触达项目的动作必须跟随团队：

| 接口 | 团队上下文 |
|---|---|
| `/api/v2/datasources`、`/my`、`/{code}/config`、`/stats`、`/sync-logs`（无 projectId） | 不要求团队；保持现有全局/用户逻辑 |
| `/api/v2/datasources/custom/parse|upload` | 要求团队上下文；项目必须属于当前团队，角色 editor/admin |
| `/api/v2/datasources/{code}/sync?projectId=` | 有 projectId 时 `requireProject(EDITOR)`；无 projectId 保持全局管理员 |
| `/api/v1/datasource/collect/{projectId}` | `requireProject(EDITOR)`，避免任意用户触发其他团队采集 |
| `/api/v1/datasource/status` | 全局健康检查，跳过团队过滤 |
| `/api/v1/llm/**`、`/api/v2/datasources` 其余管理接口 | 全局管理员，保持现状 |

- `CustomDataSourceController` 单独纳入团队 Filter（`/api/v2/datasources/custom/**`），其余 datasource 路径跳过。
- `DataSourceManagementService.assertProjectOwner` 在带 projectId 的同步/日志路径改为团队校验；`/my` 仍按用户。

### 6.7 采集配置与进度

- `CollectorService` 解析用户数据源配置时使用**项目所属团队的 owner**（`teams.owner_user_id`）而不是项目创建者；项目创建者可能是已移除的成员。
- `CollectorScheduler` 按项目团队 owner 解析有效配置。
- 同步进度 WebSocket 不再只推给创建者：`CollectorService` 事件带 teamId，`SyncProgressWebSocketHandler` 查询 active 团队成员并推送给这些用户（项目级消息），源级聚合消息仍可广播。
- 团队切换不影响采集；采集按项目自身团队运行。
- 这是本次团队化的行为变化，需在测试中覆盖“owner 配置生效、创建者移除后仍能采集、团队成员收到进度”。

## 7. 后端接口

统一前缀 `/api/v2`，返回 `Result<T>`。

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/teams` | 登录 | 我的 active 团队列表（含 active 标记） |
| POST | `/teams` | 登录 | 创建团队；创建者 admin；切换激活 |
| GET | `/teams/{id}` | 成员 | 团队详情 + 成员列表 |
| PUT | `/teams/{id}` | admin | 更新名称/描述/plan/brandConfig |
| POST | `/teams/{id}/switch` | 成员 | 切换激活团队 |
| POST | `/teams/{id}/invitations` | admin | 批量邀请 `{emails:[], role}` |
| GET | `/teams/{id}/invitations` | admin | 邀请列表 |
| DELETE | `/teams/{id}/invitations/{invitationId}` | admin | 撤销 |
| GET | `/invitations/{token}` | 公开 | 邀请预览（团队名/角色/邮箱/状态/过期） |
| POST | `/invitations/accept` | 登录 | `{token}`；邮箱匹配；激活团队 |
| PUT | `/teams/{id}/members/{userId}/role` | admin | 修改角色 `{role}` |
| DELETE | `/teams/{id}/members/{userId}` | admin | 移除成员 |
| POST | `/teams/{id}/leave` | 成员（非 owner） | 退出团队 |

**响应 VO**

- `TeamVO`：id/name/description/ownerUserId/plan/brandConfig/role/memberCount/active/createdAt/updatedAt。
- `TeamDetailVO`：TeamVO + members。
- `TeamMemberVO`：userId/nickname/email/avatarUrl/role/status/joinedAt/invitedAt。
- `InvitationVO`：id/email/role/status/expiresAt/inviteUrl/createdAt。
- `InviteResultVO`：email/success/invitationId/inviteUrl/errorCode/errorMessage。
- `InvitationPreviewVO`：teamName/role/emailMasked/status/expiresAt。
- `CreateTeamRequest`：name（1–100）、description、plan（可选，默认 free）、brandConfig（可选）。
- `UpdateTeamRequest`：name/description/plan/brandConfig 可空。
- `InviteMembersRequest`：`List<@Email String> emails`（1–20）、role。
- `AcceptInvitationRequest`：token。
- `UpdateRoleRequest`：role。

**错误码（新增 8xxx）**

| 码 | 名称 | 消息 |
|---|---|---|
| 8001 | TEAM_NOT_FOUND | 团队不存在 |
| 8002 | TEAM_FORBIDDEN | 无权访问该团队 |
| 8003 | TEAM_MEMBER_NOT_FOUND | 团队成员不存在 |
| 8004 | TEAM_ROLE_FORBIDDEN | 当前团队角色无权执行此操作 |
| 8005 | TEAM_OWNER_CANNOT_LEAVE | 团队所有者不能退出团队 |
| 8006 | INVITATION_NOT_FOUND | 邀请不存在 |
| 8007 | INVITATION_EXPIRED | 邀请已过期 |
| 8008 | INVITATION_EMAIL_MISMATCH | 邀请邮箱与当前账号不一致 |
| 8009 | INVITATION_ALREADY_USED | 邀请已被使用或撤销 |
| 8010 | TEAM_REQUIRED | 请先选择或创建团队 |
| 8011 | TEAM_MEMBER_EXISTS | 该用户已是团队成员 |
| 8012 | TEAM_OWNER_IMMUTABLE | 团队所有者不可被修改或移除 |
| 8013 | TEAM_SELF_REMOVE | 请使用退出团队接口 |

## 8. 已有资源改造

### 8.1 项目

- `projects.team_id`；`ProjectVO` 增加 teamId。
- `ProjectService.create`：当前 teamId；角色由 Controller `@RequireRole(EDITOR)` + Service 校验。
- `listProjects`：`eq(team_id, currentTeamId)`。
- `get/update/keywords`：`TeamAccessService.requireProject(..., VIEWER/EDITOR)`。
- `softDelete`：`requireProject(..., ADMIN)`。
- `ProjectController` 增加注解；`userId` 仍作为创建者传入。

### 8.2 报告

- `reports.team_id`；`ReportVO/ReportSummaryVO` 增加 teamId。
- `ReportService.create`：报告归属当前团队；项目必须属于当前团队。
- `list`：按 team_id；`get/update/archive`：`requireReport`；archive editor+。
- `ReportExportService.start`：`requireReport(VIEWER)`；任务归属用户，team 由报告决定。
- `ShareLinkService`：`requireReport(EDITOR)`；访问日志 `VIEWER`（或 admin/editor？本设计：团队内成员可看日志，编辑/管理员可管理分享）。
- `ReportEditView` 前端 viewer 只读。

### 8.3 Dashboard / 洞察 / 画像 / 竞品

- `DashboardController.checkAccess` 改为 `TeamAccessService.requireProject(VIEWER)`。
- `InsightServiceImpl`/`PersonaServiceImpl`/`CompetitorServiceImpl`：
  - 创建任务/手动写操作：`requireProject(EDITOR)`；
  - 读取/任务状态：`requireProject(VIEWER)`；
  - 删除 `task.userId` 归属判断，改为 task.projectId 的团队校验；
  - `AnalysisTask.userId` 保留创建者与每用户并发上限。
- `CustomDataSourceServiceImpl`：自定义上传按当前团队项目 + editor/admin；数据源管理/LLM 保持全局管理员，不受团队过滤。

### 8.4 前端权限

- `usePermission`：`hasRole(role)` 层级、`hasAnyRole`、`canEditContent`、`canManageTeam`；响应式依赖 `teamStore.currentTeam.role`。
- 关键按钮：
  - ProjectsView/ProjectDetail：新建/编辑/删除/关键词；
  - ReportListView：新建；ReportEditView：viewer 只读（隐藏保存/AI/模板/分享，导出仍可用）；
  - Insight/Persona/Competitor：生成/新建/编辑/删除；
  - 团队设置：管理员可见管理操作。
- 后端仍是最终权威。

## 9. 数据迁移

`db/migrations/2026-12-04-team-collaboration.sql`（幂等）：

1. 创建 `teams`、`team_members`、`team_invitations`。
2. 为每个没有 owner 团队的用户创建默认团队：
   - name = `CONCAT(LEFT(COALESCE(NULLIF(nickname,''), email), 90), '的团队')`；
   - plan free，brand_config `{}`；
   - `team_members` 插入 owner admin active。
3. `projects`/`reports` 加 `team_id`（nullable）。
4. 回填 projects.team_id = 用户最早创建的 default team（owner 团队）；
5. 回填 reports.team_id = project.team_id，project 缺失则用户默认团队。
6. `MODIFY team_id NOT NULL`，加索引/外键。
7. 校验无 orphan：`SELECT` 仅用于人工检查，不删除数据。
8. `init.sql` 同步三张新表与 team_id 列（全新环境）。
9. 迁移脚本可重复执行；默认团队仅当用户没有任何 owner 团队时创建。

新用户注册：`AuthServiceImpl.register` 调用 `TeamService.ensureDefaultTeam(user)`；`GET /teams` 也调用 ensure（防止历史用户漏迁移）。默认团队创建后设置 Redis active_team。

**`alert_rules`**：当前 schema 不存在；迁移不创建。未来告警表落地时增加 `team_id NOT NULL` 并复用团队访问服务。

## 10. 邀请邮件

- 依赖 `spring-boot-starter-mail`；不修改 `application.yml`（用户有未提交 Key），SMTP 通过标准 `SPRING_MAIL_*` 环境变量配置。
- `InvitationMailService` 用 `ObjectProvider<JavaMailSender>`：
  - 有 MailSender：发送 HTML 模板 `templates/email/team-invitation.html`（团队名、邀请人、角色、链接、7 天有效）；
  - 无 MailSender：记录 INFO 日志，不阻塞；响应仍返回 `inviteUrl`。
- 配置默认 `marketai.team.invite-base-url=http://localhost:5173/invitation/accept`；环境变量实际绑定 `MARKETAI_TEAM_INVITE_BASE_URL`，文档说明。
- 邀请 7 天过期；每日 03:30 `@Scheduled` 把 pending 且 expires_at < now 的标为 expired；对应 invited 成员行保留（待接受时再判过期）。

## 11. 前端

### 11.1 `stores/team.ts`

```ts
teams: Team[]
currentTeam: Team | null
members: TeamMember[]
loading: boolean
fetchTeams(): Promise<void>
switchTeam(id): Promise<void>   // POST switch, localStorage team id, reload
fetchMembers(id): Promise<void>
createTeam(payload): Promise<Team>
```

- 登录后 MainLayout 调 `fetchTeams`；无团队时后端 ensure 默认团队。
- `currentTeam` 持久化到 `marketai_team` + `marketai_team_id`。
- 切换团队：调用 API，写 localStorage。若当前路由是 `/projects/:id*` 或 `/reports/:id*`，资源属于旧团队，跳 `/dashboard`；其他页面 `window.location.reload()`（URL 不变，所有列表重新加载）。
- 登录/退出时清空 `marketai_team`/`marketai_team_id`；换账号不会带旧团队 Header。
- 请求返回 8002/8010 时：清空团队 localStorage，toast 提示，跳 `/dashboard` 让用户重新选择团队（避免被移出团队后卡死）。

### 11.2 `api/team.ts` / `request.ts`

- 13 个团队/邀请接口（含公开预览）。
- `request.ts` 请求拦截器读取 `localStorage['marketai_team_id']`，对 `/api/v1` 与 `/api/v2` 请求附加 `X-Team-Id`（auth/team/invitation/share 不需要但后端会忽略）。
- 团队切换/创建后写入 id。

### 11.3 `TeamSwitcher.vue`

- MainLayout Header 用户菜单左侧/旁边；显示当前团队名 + 首字母头像。
- Headless UI Menu：团队列表（role 徽标）、创建新团队、团队设置。
- 创建团队弹窗：名称（必填 ≤100）、描述；成功后切换并 reload。

### 11.4 `TeamSettingsView.vue` + `MemberManagementView.vue`

- 路由 `/team/settings`，`requiresAuth`。
- Tab：团队信息 / 成员管理 / 邀请 / 品牌定制 / 计费（占位）。
- 团队信息：name/description/plan（admin 可编辑）。
- 成员管理：表格头像/姓名/邮箱/角色下拉/状态/移除；admin 才能修改；owner 行不可操作。
- 邀请 Tab：邀请列表、状态、过期时间、撤销；`InviteMemberModal`。
- 品牌：logo URL、primaryColor (`#RRGGBB`)、watermark 文本；admin 保存。
- **品牌配置本期只存储与展示**，不覆盖报告 `coverConfig`、PDF/PPT/Excel 页眉或分享水印；接入渲染留到后续（避免与报告级品牌冲突）。
- 计费：显示 plan + “即将支持”占位。
- viewer/editor 可查看，管理操作隐藏；后端仍校验。

### 11.5 `InviteMemberModal.vue`

- 邮箱多行/逗号分隔（1–20）；角色选择；发送。
- 成功展示每个邮箱的邀请链接 + 复制；提示邮件是否已发送（后端可选）。
- 按 `InviteResultVO[]` 逐条展示成功/失败；部分成功时保留成功链接，失败条目显示 errorMessage。

### 11.6 `InvitationAcceptView.vue`

- 路由 `/invitation/accept`，`layout: 'public'`，无需登录。
- `GET /api/v2/invitations/{token}` 预览团队/角色/邮箱/状态。
- 未登录：显示“登录后接受”，跳 `/login?redirect=/invitation/accept?token=...`；登录后返回。
- 已登录：显示接受按钮；调用 accept；成功后 `teamStore.fetchTeams`、切换团队、跳 `/dashboard`。
- 邮箱不匹配/过期/已使用显示明确错误。

### 11.7 `usePermission.ts`

```ts
hasRole(role: TeamRole): boolean // admin >= editor >= viewer
hasAnyRole(roles: TeamRole[]): boolean
canEditContent: boolean
canManageTeam: boolean
```

### 11.8 路由与布局

- `/team/settings`（requiresAuth）、`/invitation/accept`（public layout）。
- MainLayout 增加 TeamSwitcher；用户菜单增加“团队设置”。
- 现有页面按角色隐藏按钮；ReportEditView viewer 只读。
- 切换团队 reload 后所有列表重新请求。

## 12. 错误与边界

- 无团队/无 active 成员：8010；团队不存在 8001；非成员 8002；角色不足 8004。
- 邀请 token 不存在 8006、过期 8007、邮箱不匹配 8008、已接受/撤销 8009。
- owner 修改/移除/退出：8012/8005。
- 邀请已 active 成员：8011。
- 团队名/角色/plan 校验用 Bean Validation；brandColor 复用 `^#[0-9A-Fa-f]{6}$`。
- 移除成员后其 active_team 若指向本团队，删除 Redis key。
- 迁移无 team_id 的孤儿项目/报告：迁移脚本保留并记录；上线前人工核对。
- 全局管理员/数据源/LLM/分享公开接口不受 TeamFilter 影响。
- 切换团队时前端重载/跳转；未保存的编辑器内容会丢失。TeamSwitcher 切换前统一 `confirm("切换团队会离开当前页面，未保存的修改将丢失")`；确认后执行切换。
- 被移出团队/团队失效时，请求返回 8002/8010，前端清空团队 localStorage 并跳 `/dashboard`，重新拉取团队列表。

## 13. 测试

- `TeamServiceTest`：创建/默认团队/列表/详情/更新/switch/leave/owner 保护/角色修改/移除。
- `InvitationServiceTest`：token/7 天/重复邀请/撤销/接受邮箱匹配/过期/已用/active 成员/邀请链接/邮件无 SMTP。
- `TeamSecurityFilterTest`：Header/Redis/首团队回退、非成员 8002、无团队 8010、ThreadLocal 清理、公开路径跳过。
- `RequireRoleAspectTest`：admin/editor/viewer 层级、无上下文。
- `TeamAccessServiceTest`：项目/报告 team 不匹配、角色不足。
- 现有 Service 测试更新：Project/Report/Dashboard/Insight/Persona/Competitor/Export/Share 使用 TeamContext；Mock `TeamAccessService`；新增跨团队隔离用例。
- 采集测试：团队 owner 的数据源配置生效；创建者被移除后仍能采集；团队成员收到进度；`/api/v1/datasource/collect` 无团队/角色不足被拒。
- 迁移脚本人工校验（MySQL）；无 `alert_rules`。
- 前端无测试框架：`npm run build` + 手工清单（创建/邀请/接受/切换/角色可见性/刷新后团队保持）。

## 14. 风险与后续

- **大范围重构**：6 个模块的归属校验全部替换；现有 350 测试需要补上下文，回归风险高。
- **迁移默认团队**：nickname 重复不影响；owner 团队取最早创建；无 owner 团队的用户补建。迁移需在低峰执行并备份。
- **active team 回退**：无 Header 时使用 Redis/首团队，保证旧前端兼容；前端上线后始终发 Header。
- **邀请邮件**：无 SMTP 时只返回链接；生产需配置 `SPRING_MAIL_*`；邮件模板中文。
- **团队切换 reload**：未保存内容丢失，已有 confirm 提示；后续可改增量刷新。
- **项目级权限**：本阶段统一团队角色；后续 `project_members` 可细化。
- **alert_rules**：未来新增时必须带 team_id 并复用 TeamAccessService。
- **全局管理员**：数据源/LLM 仍是全局能力，不属于团队 admin；避免混淆。
